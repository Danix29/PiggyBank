package io.github.danix29.piggybank

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.danix29.piggybank.backup.Backup
import io.github.danix29.piggybank.core.AssetType
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.DayPrice
import io.github.danix29.piggybank.core.Frequency
import io.github.danix29.piggybank.core.Quote
import io.github.danix29.piggybank.core.Source
import io.github.danix29.piggybank.data.AssetDraft
import io.github.danix29.piggybank.data.AssetEventKind
import io.github.danix29.piggybank.data.Ledger
import io.github.danix29.piggybank.data.PiggyDatabase
import io.github.danix29.piggybank.data.RawNotice
import io.github.danix29.piggybank.data.RecurringEntity
import io.github.danix29.piggybank.invest.QuoteClient
import io.github.danix29.piggybank.invest.QuoteParser
import io.github.danix29.piggybank.invest.QuoteUnavailable
import io.github.danix29.piggybank.sync.ImportFile
import io.github.danix29.piggybank.sync.ImportedAsset
import io.github.danix29.piggybank.sync.Importer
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

/** Made-up names, symbols and figures. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class Phase5Test {
    private val zone = ZoneId.of("Europe/Madrid")
    private val now = System.currentTimeMillis()
    private val minute = 60_000L
    private lateinit var db: PiggyDatabase
    private lateinit var ledger: Ledger
    private val dao get() = db.dao()

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), PiggyDatabase::class.java).addCallback(PiggyDatabase.DefaultAccounts).build()
        ledger = Ledger(db, zone, now = { now })
    }

    @After fun close() = db.close()

    private suspend fun plan(invested: Long, value: Long) = ledger.saveAsset(null, AssetDraft("Plan Ejemplo", AssetType.PENSION, investedMinor = invested, manualValueMinor = value))

    // ---- net worth history
    @Test fun `one point a day, the same figures twice add nothing, and the past is not rewritten`() = runBlocking {
        ledger.recordNetWorth(100, 5_000, 2_000); ledger.recordNetWorth(100, 5_000, 2_000)
        assertEquals(1, dao.netWorthPoints().size)
        ledger.recordNetWorth(100, 6_000, 2_000)
        assertEquals(listOf(6_000L), dao.netWorthPoints().map { it.liquidMinor })
        ledger.recordNetWorth(99, 1, 1)
        ledger.recordNetWorth(101, 7_000, 0)
        assertEquals(listOf(100L, 101L), dao.netWorthPoints().map { it.day })
        assertEquals(7_000L, dao.lastNetWorthPoint()!!.totalMinor)
        assertThrows(IllegalArgumentException::class.java) { runBlocking { ledger.recordNetWorth(102, 0, -1) } }
        Unit
    }

    // ---- income, sales, switches
    @Test fun `income is recorded for an asset and validated`() = runBlocking {
        val id = plan(100_000, 110_000)
        ledger.addAssetIncome(id, AssetEventKind.DIVIDEND, 1_250, now)
        assertEquals(1_250L, dao.assetEvents().single().amountMinor)
        assertThrows(IllegalArgumentException::class.java) { runBlocking { ledger.addAssetIncome(id, AssetEventKind.SALE, 10, now) } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { ledger.addAssetIncome(id, AssetEventKind.INTEREST, 0, now) } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { ledger.addAssetIncome(999, AssetEventKind.INTEREST, 10, now) } }
        ledger.deleteAssetEvent(dao.assetEvents().single().id)
        assertTrue(dao.assetEvents().isEmpty())
    }

    @Test fun `selling half takes half of the cost and records the gain`() = runBlocking {
        val id = plan(100_000, 120_000)
        ledger.sellAsset(id, 0.5, 65_000, now)
        val asset = dao.asset(id)!!
        assertEquals(listOf(50_000L, 60_000L), listOf(asset.investedMinor, asset.manualValueMinor))
        dao.assetEvents().single().let { assertEquals(listOf(AssetEventKind.SALE, 50_000L, 15_000L), listOf(it.kind, it.costMinor, it.realizedMinor)) }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { ledger.sellAsset(id, 1.5, 1, now) } }
        assertEquals(1, dao.assetEvents().size)
    }

    @Test fun `a switch moves cost and value without a gain`() = runBlocking {
        val from = plan(100_000, 120_000)
        val to = ledger.saveAsset(null, AssetDraft("Otro plan", AssetType.PENSION, investedMinor = 10_000, manualValueMinor = 10_000))
        ledger.switchFunds(from, to, 0.5, now)
        assertEquals(listOf(50_000L, 60_000L), dao.asset(from)!!.let { listOf(it.investedMinor, it.manualValueMinor) })
        assertEquals(listOf(60_000L, 70_000L), dao.asset(to)!!.let { listOf(it.investedMinor, it.manualValueMinor) })
        dao.assetEvents().single().let { assertEquals(listOf(AssetEventKind.SWITCH, 0L, to), listOf(it.kind, it.realizedMinor, it.toAssetId)) }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { ledger.switchFunds(from, from, 0.5, now) } }
        Unit
    }

    // ---- units from history
    @Test fun `old contributions get their units from the price of their day`() = runBlocking {
        ledger.addManual(-5_000, "APORTE", Category.INVESTMENT, "b100", now - minute)
        val contribution = dao.movements().single()
        val day = LocalDate.now(zone).toEpochDay()
        val id = ledger.saveAsset(null, AssetDraft("Fondo", AssetType.FUND, symbol = "F.F", quote = Quote(50.0, 0.0)), listOf(contribution.id))
        ledger.estimateUnitsFromHistory(id, listOf(DayPrice(day - 30, 10.0), DayPrice(day, 20.0)))
        assertEquals(2.5, dao.asset(id)!!.units, 1e-9)
        ledger.estimateUnitsFromHistory(id, emptyList())
        assertEquals(2.5, dao.asset(id)!!.units, 1e-9)
    }

    // ---- recurring payment into an investment
    @Test fun `a recurring charge linked to an asset becomes its contribution`() = runBlocking {
        val asset = ledger.saveAsset(null, AssetDraft("Plan Ejemplo", AssetType.PENSION))
        ledger.saveRecurring(
            RecurringEntity(name = "APORTE PLAN", amountMinor = 5_000, accountId = "b100", category = Category.OTHER, frequency = Frequency.MONTHLY, anchorDay = LocalDate.now(zone).dayOfMonth, nextDueDay = LocalDate.now(zone).toEpochDay()),
        )
        ledger.setRecurringAsset(dao.recurring().single().id, asset)
        ledger.ingest(RawNotice(Source.B100, "k", "", "Recibo de APORTE PLAN por 50,00 € cargado", now - minute))
        dao.movements().single().let { assertEquals(listOf(asset, Category.INVESTMENT), listOf(it.assetId, it.category)) }
        assertEquals(5_000L, dao.asset(asset)!!.investedMinor)
        assertThrows(IllegalArgumentException::class.java) { runBlocking { ledger.setRecurringAsset(dao.recurring().single().id, 777) } }
        ledger.deleteAsset(asset)
        assertNull(dao.recurring().single().assetId)
    }

    // ---- importer updates
    @Test fun `a file updates the assets it names only when asked, and never duplicates them`() = runBlocking {
        val importer = Importer(db, ledger, zone)
        fun file(value: Long, update: Boolean) = ImportFile(
            version = 1, updateAssets = update,
            assets = listOf(ImportedAsset(name = "Plan Ejemplo", type = AssetType.PENSION, accountId = "axa", investedMinor = 100_000, manualValueMinor = value)),
        )
        importer.run(file(110_000, false))
        importer.run(file(120_000, false))
        assertEquals(110_000L, dao.assets().single().manualValueMinor)
        importer.run(file(120_000, true)); importer.run(file(120_000, true))
        dao.assets().single().let { assertEquals(listOf(120_000L, 100_000L), listOf(it.manualValueMinor, it.investedMinor)) }
    }

    // ---- sources of prices
    private fun chartWithHistory(currency: String = "EUR") =
        """{"chart":{"result":[{"meta":{"currency":"$currency"},"timestamp":[864000,1728000,2592000],"indicators":{"quote":[{"close":[10.0,null,12.5]}]}}]}}"""

    @Test fun `history keeps real closes and drops holes`() {
        val (points, currency) = QuoteParser.history(chartWithHistory())!!
        assertEquals(listOf(DayPrice(10, 10.0), DayPrice(30, 12.5)), points)
        assertEquals("EUR", currency)
        assertEquals(0.125, QuoteParser.history(chartWithHistory("GBp"))!!.first.last().price, 1e-9)
        assertNull(QuoteParser.history("{}"))
        assertNull(QuoteParser.history("""{"chart":{"result":[{"meta":{"currency":"EUR"},"timestamp":[1],"indicators":{"quote":[{"close":[null]}]}}]}}"""))
    }

    @Test fun `the other sources are read strictly`() {
        assertEquals(190.5, QuoteParser.stooq("Symbol,Date,Time,Open,High,Low,Close,Volume\nAAPL.US,2026-12-12,22:00:09,188,192,187,190.5,100\n")!!.price, 0.0)
        assertNull(QuoteParser.stooq("Symbol,Date,Time,Open,High,Low,Close,Volume\nXXX.US,N/D,N/D,N/D,N/D,N/D,N/D,N/D\n"))
        assertNull(QuoteParser.stooq(""))
        assertEquals(50_000.0, QuoteParser.gecko("""{"bitcoin":{"eur":50000.0,"eur_24h_change":2.0}}""", "bitcoin")!!.price, 0.0)
        assertNull(QuoteParser.gecko("""{"bitcoin":{"eur":-1}}""", "bitcoin"))
        assertNull(QuoteParser.gecko("nonsense", "bitcoin"))
        assertEquals("bitcoin", QuoteParser.geckoId("BTC-EUR"))
        assertNull(QuoteParser.geckoId("ZZZ-EUR"))
    }

    private fun client(vararg answers: Pair<String, String>) = QuoteClient(now = { now }) { url, _ ->
        answers.firstOrNull { it.first in url }?.second ?: throw QuoteUnavailable("status 404")
    }

    @Test fun `when Yahoo fails the next source answers, and when all fail it is an error`() = runBlocking {
        val coin = client("coingecko" to """{"bitcoin":{"eur":40000.0}}""").quote("BTC-EUR")
        assertEquals(40_000.0, coin.price, 0.0)
        val stock = client("stooq" to "Symbol,Date,Time,Open,High,Low,Close,Volume\nAAPL.US,d,t,100,1,1,200,1\n", "USDEUR" to
            """{"chart":{"result":[{"meta":{"currency":"EUR","regularMarketPrice":0.9,"chartPreviousClose":0.9}}]}}""").quote("AAPL")
        assertEquals(180.0, stock.price, 1e-9)
        assertThrows(QuoteUnavailable::class.java) { runBlocking { client().quote("AAPL") } }
        assertThrows(QuoteUnavailable::class.java) { runBlocking { client().quote("VWCE.DE") } }
        Unit
    }

    @Test fun `the history of a symbol arrives in euros`() = runBlocking {
        val history = client("chart/URTH?" to chartWithHistory("USD"), "USDEUR" to """{"chart":{"result":[{"meta":{"currency":"EUR","regularMarketPrice":0.5,"chartPreviousClose":0.5}}]}}""").history("URTH")
        assertEquals(5.0, history.first().price, 1e-9)
        assertThrows(QuoteUnavailable::class.java) { runBlocking { client().history("URTH") } }
        Unit
    }

    // ---- backup
    @Test fun `the history and the events survive a backup`() = runBlocking {
        val id = plan(100_000, 120_000)
        ledger.recordNetWorth(100, 5_000, 120_000); ledger.addAssetIncome(id, AssetEventKind.INTEREST, 300, now); ledger.sellAsset(id, 0.25, 31_000, now)
        val before = ledger.snapshot()
        val file = Backup.seal(before, "correcto caballo".toCharArray())
        ledger.wipe()
        assertTrue(dao.netWorthPoints().isEmpty() && dao.assetEvents().isEmpty())
        ledger.restore(Backup.open(file, "correcto caballo".toCharArray()))
        assertEquals(before, ledger.snapshot())
    }
}
