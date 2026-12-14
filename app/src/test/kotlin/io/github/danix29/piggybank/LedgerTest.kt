package io.github.danix29.piggybank

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.Frequency
import io.github.danix29.piggybank.core.Kind
import io.github.danix29.piggybank.core.Reason
import io.github.danix29.piggybank.core.Source
import io.github.danix29.piggybank.data.Ledger
import io.github.danix29.piggybank.data.NoticeEntity
import io.github.danix29.piggybank.data.NoticeStatus
import io.github.danix29.piggybank.data.PiggyDatabase
import io.github.danix29.piggybank.data.RawNotice
import io.github.danix29.piggybank.data.RecurringEntity
import io.github.danix29.piggybank.data.balances
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

/** All texts here are synthetic. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class LedgerTest {
    private val zone = ZoneId.of("Europe/Madrid")
    private val day = LocalDate.of(2026, 12, 13)
    private val noon = day.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
    private val minute = 60_000L
    private lateinit var db: PiggyDatabase
    private lateinit var ledger: Ledger

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), PiggyDatabase::class.java)
            .addCallback(PiggyDatabase.DefaultAccounts).build()
        ledger = Ledger(db, zone, now = { noon })
    }

    @After fun close() = db.close()

    private fun bank(text: String = "Compra de 1,50 € en CAFE EJEMPLO", at: Long = noon, key: String = "b$at", source: Source = Source.B100) =
        RawNotice(source, key, "", text, at)

    private fun wallet(text: String = "1,50 € con Visa", title: String = "CAFE EJEMPLO", at: Long = noon) =
        RawNotice(Source.GOOGLE_WALLET, "w$at", title, text, at)

    private suspend fun all() = db.dao().movements()
    private suspend fun only() = all().single()
    private suspend fun balance(account: String = "b100") = balances(db.dao().accounts(), all())[account]

    @Test fun `wallet and bank become one movement with the bank account`() = runBlocking {
        ledger.ingest(wallet())
        ledger.ingest(bank(at = noon + minute))
        assertEquals("b100", only().accountId)
        assertEquals(-150, only().amountMinor)
        assertEquals(2, db.dao().parts(only().id).size)
    }

    @Test fun `rereading the same notice changes nothing`() = runBlocking {
        repeat(3) { ledger.ingest(bank()) }
        assertEquals(1, all().size)
    }

    @Test fun `same notification id with a new time is another purchase`() = runBlocking {
        ledger.ingest(bank(key = "fixed"))
        ledger.ingest(bank(key = "fixed", at = noon + 5 * minute))
        assertEquals(2, all().count { !it.pending })
    }

    @Test fun `quick repeat of the same notice asks`() = runBlocking {
        ledger.ingest(bank(key = "fixed"))
        ledger.ingest(bank(key = "fixed", at = noon + 10_000))
        val doubt = all().single { it.pending }
        assertEquals(Reason.REPEATED, doubt.reviewReason)
        ledger.resolveReview(doubt.id, same = true)
        assertEquals(1, all().size)
    }

    @Test fun `notice left by a crash is processed once`() = runBlocking {
        db.dao().addNotice(NoticeEntity(source = Source.B100, notifKey = "k", title = "", text = "Compra de 1,50 € en CAFE EJEMPLO", originAt = noon))
        ledger.processPending()
        ledger.processPending()
        assertEquals(1, all().size)
        assertTrue(db.dao().pendingNotices().isEmpty())
    }

    @Test fun `simultaneous notices give one movement`() = runBlocking {
        listOf(wallet(), bank()).map { async(Dispatchers.IO) { ledger.ingest(it) } }.awaitAll()
        assertEquals(1, all().size)
    }

    @Test fun `unmerge restores both and survives a reread`() = runBlocking {
        ledger.ingest(wallet())
        ledger.ingest(bank())
        ledger.unmerge(only().id)
        assertEquals(2, all().count { !it.pending })
        ledger.ingest(wallet())
        ledger.ingest(bank())
        assertEquals(2, all().size)
    }

    @Test fun `doubt does not count until it is answered`() = runBlocking {
        ledger.setBalance("b100", 10_000)
        ledger.ingest(wallet(title = "FARMACIA LUNA", at = noon + minute))
        ledger.ingest(bank(at = noon + 2 * minute))
        assertEquals(10_000L, balance())
        val doubt = all().single { it.pending }
        assertEquals(Reason.DIFFERENT_MERCHANT, doubt.reviewReason)
        ledger.resolveReview(doubt.id, same = false)
        assertEquals(9_850L, balance())
    }

    @Test fun `confirmed shops are remembered`() = runBlocking {
        ledger.ingest(wallet(title = "FARMACIA LUNA"))
        ledger.ingest(bank())
        ledger.resolveReview(all().single { it.pending }.id, same = true)
        assertEquals("b100", only().accountId)
        ledger.ingest(wallet(title = "FARMACIA LUNA", at = noon + 60 * minute))
        ledger.ingest(bank(at = noon + 61 * minute))
        assertEquals(2, all().size)
        assertFalse(all().any { it.pending })
    }

    @Test fun `foreign payment ends with the amount in euros`() = runBlocking {
        ledger.ingest(wallet(text = "¥1200 con Visa"))
        assertTrue(only().pending)
        ledger.ingest(bank(text = "Compra de 7,42 € en CAFE EJEMPLO"))
        ledger.resolveReview(all().single { it.reviewOf != null }.id, same = true)
        assertEquals(-742, only().amountMinor)
        assertFalse(only().pending)
    }

    @Test fun `own transfer is internal and moves both balances`() = runBlocking {
        ledger.setBalance("b100", 0)
        ledger.setBalance("santander", 10_000)
        ledger.ingest(bank("Transferencia realizada de 50,00 € a MI CUENTA", noon + minute, source = Source.SANTANDER))
        ledger.ingest(bank("Transferencia recibida de 50,00 €", noon + 2 * minute))
        assertTrue(all().all { it.internal })
        assertEquals(5_000L, balance("b100"))
        assertEquals(5_000L, balance("santander"))
        ledger.unlinkTransfer(all().first().id)
        assertFalse(all().any { it.internal })
    }

    @Test fun `unknown wording waits for the user`() = runBlocking {
        ledger.ingest(bank("Novedad en tu cuenta: 50,00 €"))
        assertTrue(only().pending)
        ledger.confirmDirection(only().id, income = true)
        assertEquals(5_000, only().amountMinor)
        assertFalse(only().pending)
    }

    @Test fun `correction teaches the shop`() = runBlocking {
        ledger.ingest(bank())
        assertEquals(Category.FOOD, only().category)
        ledger.setCategory(only().id, Category.ONLINE)
        ledger.ingest(bank(at = noon + 30 * minute))
        assertTrue(all().all { it.category == Category.ONLINE })
    }

    @Test fun `balance starts at the adjustment`() = runBlocking {
        ledger.ingest(bank(at = noon - minute))
        assertNull(balance())
        ledger.setBalance("b100", 10_000)
        assertEquals(10_000L, balance())
        ledger.ingest(bank(at = noon + minute))
        assertEquals(9_850L, balance())
    }

    @Test fun `charge advances its recurring payment once`() = runBlocking {
        val id = db.dao().putRecurring(
            RecurringEntity(name = "Gimnasio Sol", amountMinor = 3_000, accountId = "b100", category = Category.OTHER, frequency = Frequency.MONTHLY, anchorDay = 13, nextDueDay = day.toEpochDay()),
        )
        ledger.ingest(bank("Recibo de GIMNASIO SOL por 30,00 € cargado"))
        ledger.ingest(bank("Recibo de GIMNASIO SOL por 30,00 € cargado"))
        assertEquals(day.plusMonths(1).toEpochDay(), db.dao().recurring(id)!!.nextDueDay)
        assertEquals(id, only().recurringId)
    }

    @Test fun `merged and deleted movements leave a tombstone`() = runBlocking {
        ledger.ingest(wallet(title = "FARMACIA LUNA"))
        ledger.ingest(bank())
        val doubt = all().single { it.pending }
        assertTrue(db.dao().outbox(10).single { it.uid == doubt.uid }.deleted)
        ledger.resolveReview(doubt.id, same = true)
        val left = only()
        assertFalse(db.dao().outbox(10).single { it.uid == left.uid }.deleted)
        ledger.delete(left.id)
        assertTrue(db.dao().outbox(10).all { it.deleted })
        assertTrue(all().isEmpty())
    }

    @Test fun `deleted movement does not come back on reread`() = runBlocking {
        ledger.ingest(bank())
        ledger.delete(only().id)
        ledger.ingest(bank())
        assertTrue(all().isEmpty())
    }

    @Test fun `manual movement absorbs its later notice and keeps the typed text`() = runBlocking {
        ledger.addManual(-150, "Cafe ejemplo con Ana", Category.FOOD, "b100", noon)
        ledger.ingest(bank(at = noon + minute))
        assertEquals("Cafe ejemplo con Ana", only().concept)
        assertEquals(Kind.OTHER, only().kind)
    }

    @Test fun `notice updated in place counts once`() = runBlocking {
        ledger.ingest(bank("Procesando tu compra", key = "k"))
        ledger.ingest(bank(key = "k"))
        ledger.ingest(bank("Compra de 1,50 € en CAFE EJEMPLO completada", key = "k"))
        assertEquals(-150, only().amountMinor)
    }

    @Test fun `unreadable notices are kept for later`() = runBlocking {
        ledger.ingest(bank("Tienes un aviso nuevo"))
        assertEquals(NoticeStatus.UNRECOGNIZED, db.dao().notice(1)!!.status)
        assertTrue(all().isEmpty())
    }

    @Test fun `changing a rule can also change what followed it`() = runBlocking {
        ledger.ingest(bank("Compra de 1,00 € en TIENDA SOL", key = "a"))
        ledger.setCategory(only().id, Category.ONLINE)
        ledger.ingest(bank("Compra de 2,00 € en TIENDA SOL MADRID", at = noon + 5 * minute, key = "b"))
        ledger.ingest(bank("Compra de 3,00 € en TIENDA SOL", at = noon + 9 * minute, key = "c"))
        val gift = all().single { it.amountMinor == -300L }
        db.dao().updateMovement(gift.copy(category = Category.GIFTS, categoryByUser = true))
        assertEquals(setOf(Category.ONLINE, Category.GIFTS), all().map { it.category }.toSet())

        ledger.changeRule("tienda sol", Category.CLOTHES, older = false)
        assertEquals(Category.CLOTHES, db.dao().rules().single().category)
        assertEquals(2, all().count { it.category == Category.ONLINE })
        db.dao().putRule(io.github.danix29.piggybank.data.RuleEntity("tienda sol", Category.ONLINE))
        ledger.changeRule("tienda sol", Category.HOBBIES, older = true)
        assertEquals(mapOf(-100L to Category.HOBBIES, -200L to Category.HOBBIES, -300L to Category.GIFTS), all().associate { it.amountMinor to it.category })

        ledger.deleteRule("tienda sol")
        assertTrue(db.dao().rules().isEmpty())
        assertEquals("what was classified stays", 2, all().count { it.category == Category.HOBBIES })
    }

    @Test fun `a forgotten alias is asked about again`() = runBlocking {
        suspend fun pair(at: Long) {
            ledger.ingest(wallet(title = "LA TASCA", at = at))
            ledger.ingest(bank("Compra de 1,50 € en HOSTELERIA NORTE", at = at + minute))
        }
        pair(noon)
        ledger.resolveReview(all().single { it.reviewOf != null }.id, same = true)
        pair(noon + 60 * minute)
        assertEquals("learned", 0, all().count { it.reviewOf != null })
        ledger.deleteAlias(db.dao().aliases().single())
        pair(noon + 120 * minute)
        assertEquals(1, all().count { it.reviewOf != null })
    }

    @Test fun `joining two payments keeps the note`() = runBlocking {
        ledger.ingest(wallet(title = "LA TASCA"))
        ledger.ingest(bank("Compra de 1,50 € en HOSTELERIA NORTE", at = noon + minute))
        val doubt = all().single { it.reviewOf != null }
        ledger.setNote(doubt.id, "cena")
        ledger.resolveReview(doubt.id, same = true)
        assertEquals("cena", only().note)
    }
}
