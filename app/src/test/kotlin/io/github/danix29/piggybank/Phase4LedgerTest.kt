package io.github.danix29.piggybank

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.danix29.piggybank.backup.Backup
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.Source
import io.github.danix29.piggybank.core.tripTag
import io.github.danix29.piggybank.data.DebtEntity
import io.github.danix29.piggybank.data.GoalEntity
import io.github.danix29.piggybank.data.Ledger
import io.github.danix29.piggybank.data.PiggyDatabase
import io.github.danix29.piggybank.data.RawNotice
import io.github.danix29.piggybank.data.TripEntity
import io.github.danix29.piggybank.data.WishEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

/** Made-up names and amounts. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class Phase4LedgerTest {
    private val zone = ZoneId.of("Europe/Madrid")
    private val now = System.currentTimeMillis()
    private val minute = 60_000L
    private lateinit var db: PiggyDatabase
    private lateinit var ledger: Ledger
    private val dao get() = db.dao()
    private val today get() = LocalDate.now(zone)

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), PiggyDatabase::class.java).addCallback(PiggyDatabase.DefaultAccounts).build()
        ledger = Ledger(db, zone, now = { now })
    }

    @After fun close() = db.close()

    private suspend fun spend(minor: Long, concept: String, at: Long = now - minute) = ledger.addManual(minor, concept, Category.OTHER, "b100", at)
    private suspend fun lastId() = dao.movements().maxOf { it.id }

    @Test fun `goals are validated, topped up and never negative`() = runBlocking {
        ledger.saveGoal(GoalEntity(name = " Portátil ", targetMinor = 100_000))
        val id = dao.goals().single().id
        assertEquals("Portátil", dao.goals().single().name)
        ledger.addToGoal(id, 30_000); ledger.addToGoal(id, -50_000)
        assertEquals(0L, dao.goals().single().savedMinor)
        ledger.addToGoal(id, 30_000)
        assertEquals(30_000L, dao.goal(id)!!.savedMinor)
        listOf(GoalEntity(name = "", targetMinor = 1), GoalEntity(name = "x", targetMinor = 0), GoalEntity(name = "x".repeat(41), targetMinor = 1), GoalEntity(name = "x", targetMinor = 1, savedMinor = -1))
            .forEach { assertThrows(IllegalArgumentException::class.java) { runBlocking { ledger.saveGoal(it) } } }
        ledger.deleteGoal(id)
        assertTrue(dao.goals().isEmpty())
    }

    @Test fun `wishes keep a priority between one and three`() = runBlocking {
        ledger.saveWish(WishEntity(name = "Teclado", priceMinor = 9_000, priority = 1))
        assertThrows(IllegalArgumentException::class.java) { runBlocking { ledger.saveWish(WishEntity(name = "Raro", priceMinor = 10, priority = 4)) } }
        ledger.setWishBought(dao.wishes().single().id, true)
        assertTrue(dao.wishes().single().bought)
    }

    @Test fun `payments linked to a debt reduce it, and only payments can be linked`() = runBlocking {
        ledger.saveDebt(DebtEntity(name = "Préstamo", startMinor = 100_000, installmentMinor = 10_000))
        val debt = dao.debts().single().id
        spend(-10_000, "Cuota"); val first = lastId()
        spend(-10_000, "Cuota"); val second = lastId()
        ledger.addManual(500, "Ingreso", Category.OTHER, "b100", now - minute)
        ledger.setDebtOf(first, debt); ledger.setDebtOf(second, debt)
        assertEquals(20_000L, dao.paidOnDebt(debt))
        assertThrows(IllegalArgumentException::class.java) { runBlocking { ledger.setDebtOf(lastId(), debt) } }
        ledger.setDebtOf(second, null)
        assertEquals(10_000L, dao.paidOnDebt(debt))
        ledger.deleteDebt(debt)
        assertTrue(dao.debts().isEmpty() && dao.movements().all { it.debtId == null })
    }

    @Test fun `an incoming payment settles a shared expense and is taken off the spending`() = runBlocking {
        spend(-6_000, "CENA SOL"); val dinner = lastId()
        ledger.addOwed("Marta", 3_000, "Cena", dinner)
        val owed = dao.owedList().single().id
        ledger.addManual(3_000, "Bizum de Marta", Category.OTHER, "b100", now - 30_000); val bizum = lastId()
        ledger.settleOwed(owed, bizum)
        assertEquals(3_000L, dao.owedList().single().settledMinor)
        assertEquals(dinner, dao.movement(bizum)!!.refundOf)
        assertThrows("more than what is owed", IllegalArgumentException::class.java) { runBlocking { ledger.settleOwed(owed, bizum) } }
        ledger.deleteOwed(owed)
        assertTrue(dao.owedList().isEmpty())
    }

    @Test fun `without a linked payment the income leaves the statistics`() = runBlocking {
        ledger.addOwed("Pablo", 2_000, "Entradas", null)
        ledger.addManual(2_000, "Bizum de Pablo", Category.OTHER, "b100", now - minute)
        ledger.settleOwed(dao.owedList().single().id, lastId())
        assertTrue(dao.movement(lastId())!!.excluded)
        ledger.addOwed("Luis", 1_000, "Café", null)
        ledger.settleOwedAmount(dao.owedList().last().id, 400)
        assertEquals(400L, dao.owedList().last().settledMinor)
        assertThrows(IllegalArgumentException::class.java) { runBlocking { ledger.settleOwedAmount(dao.owedList().last().id, 700) } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { ledger.addOwed("Nadie", 0, "", null) } }
        Unit
    }

    @Test fun `a trip tags what is spent inside its dates, before and after it is created`() = runBlocking {
        spend(-1_000, "ANTES")
        val trip = TripEntity(name = "Escapada", startDay = today.minusDays(1).toEpochDay(), endDay = today.plusDays(2).toEpochDay(), budgetMinor = 50_000)
        ledger.saveTrip(trip)
        val tag = tripTag(dao.trips().single().toCore())
        assertEquals(setOf(tag), dao.allTags().filter { it.movementId == lastId() }.map { it.tag }.toSet())
        ledger.ingest(RawNotice(Source.B100, "k1", "", "Compra de 12,00 € en CAFE SOL con tu tarjeta *1234", now - 10_000))
        assertEquals(2, dao.allTags().count { it.tag == tag })
        ledger.addManual(900, "Ingreso", Category.OTHER, "b100", now - minute)
        assertEquals("income is not trip spending", 2, dao.allTags().count { it.tag == tag })
        ledger.saveTrip(dao.trips().single().copy(startDay = today.plusDays(1).toEpochDay()))
        assertEquals("moving the dates retags", 0, dao.allTags().count { it.tag == tag })
        assertThrows(IllegalArgumentException::class.java) { runBlocking { ledger.saveTrip(trip.copy(id = 0, endDay = trip.startDay - 1)) } }
        ledger.deleteTrip(dao.trips().single().id)
        assertTrue(dao.trips().isEmpty() && dao.allTags().none { it.tag == tag })
    }

    @Test fun `everything survives a backup and a wipe`() = runBlocking {
        ledger.saveGoal(GoalEntity(name = "Viaje", targetMinor = 5_000)); ledger.saveWish(WishEntity(name = "Libro", priceMinor = 1_000))
        ledger.saveDebt(DebtEntity(name = "Préstamo", startMinor = 9_000)); ledger.addOwed("Marta", 500, "", null)
        ledger.saveTrip(TripEntity(name = "Viaje", startDay = 1, endDay = 2))
        val before = ledger.snapshot()
        assertTrue(before.run { listOf(goals, wishes, debts, owed, trips).all { it.isNotEmpty() } })
        val file = Backup.seal(before, "correcto caballo".toCharArray())
        ledger.wipe()
        assertTrue(dao.goals().isEmpty() && dao.trips().isEmpty() && dao.owedList().isEmpty())
        ledger.restore(Backup.open(file, "correcto caballo".toCharArray()))
        assertEquals(before, ledger.snapshot())
        assertNull(dao.movements().firstOrNull()?.debtId)
    }
}
