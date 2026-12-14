package io.github.danix29.piggybank

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.danix29.piggybank.core.AssetType
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.Kind
import io.github.danix29.piggybank.core.Quote
import io.github.danix29.piggybank.core.Source
import io.github.danix29.piggybank.core.Statement
import io.github.danix29.piggybank.core.StatementRow
import io.github.danix29.piggybank.data.AssetDraft
import io.github.danix29.piggybank.data.AssetEntity
import io.github.danix29.piggybank.data.Ledger
import io.github.danix29.piggybank.data.PiggyDatabase
import io.github.danix29.piggybank.data.RawNotice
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

/** Made-up funds and amounts. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class InvestmentLedgerTest {
    private val zone = ZoneId.of("Europe/Madrid")
    private val day = LocalDate.of(2026, 12, 13)
    private fun at(date: LocalDate, hour: Int = 12) = date.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
    private var clock = at(day)
    private lateinit var db: PiggyDatabase
    private lateinit var ledger: Ledger
    private val dao get() = db.dao()

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), PiggyDatabase::class.java)
            .addCallback(PiggyDatabase.DefaultAccounts).build()
        ledger = Ledger(db, zone, now = { clock })
    }

    @After fun close() = db.close()

    private val fund = AssetDraft("Fondo Mundo", AssetType.FUND, "myinvestor", isin = "IE00B03HD191", symbol = "FUND.F", quote = Quote(50.0, 0.5))
    private suspend fun asset(): AssetEntity = dao.assets().single()
    private suspend fun contribute(minor: Long, concept: String = "Aportacion periodica", date: LocalDate = day.plusDays(1), account: String = "myinvestor"): Long {
        ledger.addManual(minor, concept, Category.INVESTMENT, account, at(date))
        return dao.movements().maxOf { it.id }
    }

    @Test fun `assigning once teaches the next contributions and estimates the units`() = runBlocking {
        val id = ledger.saveAsset(null, fund)
        val first = contribute(-10_000)
        assertNull("nothing says which fund it is", dao.movement(first)!!.assetId)
        ledger.assignContributions(listOf(first), id)
        assertEquals(10_000L to 2.0, asset().let { it.investedMinor to it.units })
        ledger.applyQuotes(mapOf("FUND.F" to Quote(100.0, null)))
        val second = contribute(-10_000, "APORTACIÓN PERIÓDICA 02")
        assertEquals(id, dao.movement(second)!!.assetId)
        assertEquals(20_000L to 3.0, asset().let { it.investedMinor to it.units })
        assertTrue(asset().unitsEstimated)
        assertEquals(30_000L, asset().holding.currentValueMinor)
    }

    @Test fun `a notice and a statement find their fund by themselves`() = runBlocking {
        ledger.saveAsset(null, fund)
        ledger.ingest(RawNotice(Source.MYINVESTOR, "k", "", "Transferencia enviada de 50,00 € a Aportacion IE00B03HD191", at(day.plusDays(1))))
        val row = StatementRow(day.plusDays(1), "Aportación fondo mundo", Kind.OTHER, -2_500)
        ledger.importStatement("myinvestor", Statement(listOf(row), consistent = true), updateBalance = false)
        assertEquals(listOf(Category.INVESTMENT, Category.INVESTMENT), dao.movements().map { it.category })
        assertEquals(7_500L, asset().investedMinor)
        assertEquals(1.5, asset().units, 1e-9)
    }

    @Test fun `corrections and deletions keep the investment adding up`() = runBlocking {
        val id = ledger.saveAsset(null, fund)
        val one = contribute(-10_000)
        ledger.assignContributions(listOf(one), id)
        val two = contribute(-5_000)
        ledger.update(two, -7_000, "Aportacion periodica", "myinvestor", at(day.plusDays(1)))
        assertEquals(17_000L to 3.4, asset().let { it.investedMinor to it.units })
        ledger.setCategory(one, Category.OTHER)
        assertNull(dao.movement(one)!!.assetId)
        assertEquals(7_000L, asset().investedMinor)
        ledger.delete(two)
        assertEquals(0L to 0.0, asset().let { it.investedMinor to it.units })
    }

    @Test fun `money that comes back reduces the investment`() = runBlocking {
        val id = ledger.saveAsset(null, fund)
        ledger.assignContributions(listOf(contribute(-10_000)), id)
        contribute(4_000)
        assertEquals(6_000L, asset().investedMinor)
        assertEquals(1.2, asset().units, 1e-9)
    }

    @Test fun `typed figures already include the earlier contributions`() = runBlocking {
        val old = contribute(-10_000, date = day.minusDays(30))
        val id = ledger.saveAsset(null, fund.copy(investedMinor = 50_000, units = 12.3456, unitsExact = true), contributions = listOf(old))
        assertEquals(id, dao.movement(old)!!.assetId)
        assertEquals(50_000L to 12.3456, asset().let { it.investedMinor to it.units })
        assertFalse(asset().unitsEstimated)
        ledger.delete(old)
        assertEquals(50_000L, asset().investedMinor)
        contribute(-5_000)
        assertEquals("the rule was learned from the old one", 55_000L, asset().investedMinor)
        assertEquals(13.3456, asset().units, 1e-9)
        assertTrue("the last part is a guess again", asset().unitsEstimated)
    }

    @Test fun `without typed figures everything comes from the contributions`() = runBlocking {
        val old = listOf(contribute(-10_000, date = day.minusDays(60)), contribute(-20_000, "Otra cosa", day.minusDays(30)))
        val id = ledger.saveAsset(null, fund, old)
        assertEquals(30_000L to 6.0, asset().let { it.investedMinor to it.units })
        val exact = fund.copy(units = 5.5, unitsExact = true)
        ledger.saveAsset(id, exact)
        assertEquals(30_000L to 5.5, asset().let { it.investedMinor to it.units })
        assertFalse(asset().unitsEstimated)
    }

    @Test fun `renaming changes no figure and correcting the cost keeps the gain`() = runBlocking {
        val id = ledger.saveAsset(null, fund.copy(investedMinor = 10_000))
        ledger.applyQuotes(mapOf("FUND.F" to Quote(60.0, 1.0)))
        val before = asset()
        assertEquals(20.0, before.holding.gainPct!!, 1e-9)
        clock += 1_000
        val same = fund.copy(quote = null, investedMinor = before.investedMinor, units = before.units)
        ledger.saveAsset(id, same.copy(name = "Otro nombre"))
        assertEquals(before.copy(name = "Otro nombre"), asset())
        ledger.saveAsset(id, same.copy(investedMinor = 20_000))
        assertEquals(20.0, asset().holding.gainPct!!, 1e-9)
        assertEquals(24_000L, asset().holding.currentValueMinor)
    }

    @Test fun `approximate units are used until somebody knows better`() = runBlocking {
        ledger.saveAsset(null, fund.copy(quote = null, investedMinor = 10_000, units = 2.5))
        ledger.applyQuotes(mapOf("FUND.F" to Quote(50.0, null)))
        assertEquals(12_500L, asset().holding.currentValueMinor)
        assertTrue(asset().unitsEstimated)
    }

    @Test fun `the first price turns the money into units`() = runBlocking {
        ledger.saveAsset(null, fund.copy(quote = null, investedMinor = 10_000))
        assertEquals(10_000L, asset().holding.currentValueMinor)
        ledger.applyQuotes(mapOf("OTHER" to Quote(1.0, null), "FUND.F" to Quote(Double.NaN, null)))
        assertNull(asset().lastPrice)
        ledger.applyQuotes(mapOf("FUND.F" to Quote(25.0, Double.NaN, "USD")))
        assertEquals(listOf(4.0, 25.0, null, "USD"), asset().let { listOf(it.units, it.lastPrice, it.dayChangePct, it.quoteCurrency) })
    }

    @Test fun `a plan without price is worth what the user says plus what came later`() = runBlocking {
        val plan = AssetDraft("Plan Ejemplo", AssetType.PENSION, "axa", investedMinor = 80_000, manualValueMinor = 85_000)
        ledger.saveAsset(null, plan)
        contribute(-5_000, "PLAN EJEMPLO", account = "axa")
        assertEquals(85_000L, asset().investedMinor)
        assertEquals(90_000L, asset().holding.currentValueMinor)
        assertEquals(5_000L, asset().holding.gainMinor)
    }

    @Test fun `what is waiting for an answer does not count`() = runBlocking {
        ledger.saveAsset(null, fund)
        val id = contribute(-10_000, "Aportación IE00B03HD191")
        ledger.put(dao.movement(id)!!.copy(needsCheck = true))
        assertEquals(0L, asset().investedMinor)
        ledger.confirmDirection(id, income = false)
        assertEquals(10_000L, asset().investedMinor)
    }

    @Test fun `deleting an investment keeps its movements and forgets its rules`() = runBlocking {
        val id = ledger.saveAsset(null, fund)
        ledger.assignContributions(listOf(contribute(-10_000)), id)
        ledger.deleteAsset(id)
        assertNull(dao.movements().single().assetId)
        assertTrue(dao.assetRules().isEmpty() && dao.assets().isEmpty())
        contribute(-1)
        assertEquals(2, dao.movements().size)
    }
}
