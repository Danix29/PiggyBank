package io.github.danix29.piggybank

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.danix29.piggybank.core.AssetType
import io.github.danix29.piggybank.data.AssetEntity
import io.github.danix29.piggybank.data.Ledger
import io.github.danix29.piggybank.data.PiggyDatabase
import io.github.danix29.piggybank.invest.Found
import io.github.danix29.piggybank.invest.PortfolioRefresher
import io.github.danix29.piggybank.invest.QuoteClient
import io.github.danix29.piggybank.invest.QuoteUnavailable
import io.github.danix29.piggybank.invest.RefreshResult
import io.github.danix29.piggybank.invest.TooManyRequests
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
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

/** Answers with the real shape of each service and made-up figures. Nothing here uses the network. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class QuotesTest {
    private lateinit var db: PiggyDatabase
    private lateinit var ledger: Ledger
    private var clock = 1_000_000_000L
    private val asked = mutableListOf<String>()
    private val dao get() = db.dao()

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), PiggyDatabase::class.java)
            .addCallback(PiggyDatabase.DefaultAccounts).build()
        ledger = Ledger(db, now = { clock })
    }

    @After fun close() = db.close()

    private fun chart(price: String, previous: String, currency: String) =
        """{"chart":{"result":[{"meta":{"currency":"$currency","symbol":"X","regularMarketPrice":$price,"chartPreviousClose":$previous,"extra":{"a":[1]}},"timestamp":[1]}],"error":null}}"""

    private val missing = """{"chart":{"result":null,"error":{"code":"Not Found","description":"No data found"}}}"""

    private fun client(vararg answers: Pair<String, String>) = QuoteClient(now = { clock }) { url, _ ->
        synchronized(asked) { asked += url }
        answers.firstOrNull { it.first in url }?.second ?: throw QuoteUnavailable("status 404")
    }

    @Test fun `price in euros with the change of the day`() = runBlocking {
        val quote = client("chart/VWCE.DE?" to chart("165.0", "160.0", "EUR")).quote("VWCE.DE")
        assertEquals(165.0, quote.price, 0.0)
        assertEquals(3.125, quote.dayChangePct!!, 1e-9)
        assertTrue("five days would compare with last week", asked.single().endsWith("interval=1d&range=1d"))
    }

    @Test fun `dollars are converted and the rate is reused for an hour`() = runBlocking {
        val client = client("chart/AAPL?" to chart("200", "100", "USD"), "USDEUR" to chart("0.9", "0.8", "EUR"))
        assertEquals(180.0, client.quote("AAPL").price, 1e-9)
        assertEquals("the change is the one of the share, not of the currency", 100.0, client.quote("AAPL").dayChangePct!!, 1e-9)
        assertEquals("USD", client.quote("AAPL").currency)
        assertEquals(1, asked.count { "USDEUR" in it })
        clock += 3_600_000
        client.quote("AAPL")
        assertEquals(2, asked.count { "USDEUR" in it })
        client.clear()
        client.quote("AAPL")
        assertEquals(3, asked.count { "USDEUR" in it })
    }

    @Test fun `pence are not pounds`() = runBlocking {
        val quote = client("VOD.L?" to chart("115.5", "110", "GBp"), "GBPEUR" to chart("1.2", "1.2", "EUR")).quote("VOD.L")
        assertEquals(1.386, quote.price, 1e-9)
        assertEquals(5.0, quote.dayChangePct!!, 1e-9)
    }

    @Test fun `an answer that cannot be trusted gives no price`() {
        listOf(missing, "", "<html>", "{}", chart("null", "1", "EUR"), chart("-5", "1", "EUR"), chart("0", "1", "EUR"), chart("5", "1", "???")).forEach { answer ->
            assertThrows(answer, QuoteUnavailable::class.java) { runBlocking { client("chart/" to answer).quote("X") } }
        }
        assertThrows(QuoteUnavailable::class.java) { runBlocking { client("chart/X" to chart("5", "1", "USD")).quote("X") } }
        listOf("../x", "a b", "https://example.com", "FT:nope", "").forEach { symbol ->
            asked.clear()
            assertThrows(symbol, QuoteUnavailable::class.java) { runBlocking { client().quote(symbol) } }
            assertTrue("nothing strange is even asked", asked.isEmpty())
        }
        runBlocking { assertNull(client("chart/" to chart("5", "null", "EUR")).quote("X").dayChangePct) }
    }

    @Test fun `search keeps what can be owned`() = runBlocking {
        val answer = """{"quotes":[
            {"symbol":"VWCE.DE","longname":"Fondo Mundial","shortname":"FM","quoteType":"ETF","exchDisp":"XETRA"},
            {"symbol":"BTC-EUR","shortname":"Bitcoin EUR","quoteType":"CRYPTOCURRENCY"},
            {"symbol":"^GSPC","shortname":"Un índice","quoteType":"INDEX"},{"symbol":"a/../b","quoteType":"ETF"},{"name":"sin símbolo"}]}"""
        val found = client("search?q=fondo%20mundial&" to answer).search("  fondo mundial ")
        assertEquals(listOf(Found("VWCE.DE", "Fondo Mundial", AssetType.ETF_STOCK, "XETRA"), Found("BTC-EUR", "Bitcoin EUR", AssetType.CRYPTO, "")), found)
        assertTrue(client("search" to "nope").search("xx").isEmpty())
        assertTrue(client().search(" a ").isEmpty())
    }

    private val page = """<h1 class="mod-tearsheet-overview__header__name mod-tearsheet-overview__header__name--large">Fondo &amp; Ejemplo EUR Acc</h1>
        <span class="mod-ui-data-list__label" title="x">Price (EUR)</span><span class="mod-ui-data-list__value">1,062.50</span></li><li><span title="y">Today&#39;s Change</span><span class="mod-ui-data-list__value"><span class="mod-format--neg"><i class="i"></i>-0.096 / -0.15%</span></span>"""

    @Test fun `a fund that yahoo does not know comes from the second source`() = runBlocking {
        val client = client("search" to """{"quotes":[]}""", "ft.com/data/funds/tearsheet/summary?s=IE00B03HD191:EUR" to page)
        val found = client.search("ie00b03hd191").single()
        assertEquals(Found("FT:IE00B03HD191", "Fondo & Ejemplo EUR Acc", AssetType.FUND, "Financial Times"), found)
        val quote = client.quote(found.symbol)
        assertEquals(1_062.5, quote.price, 0.0)
        assertEquals(-0.15, quote.dayChangePct!!, 1e-6)
        assertTrue(client("search" to """{"quotes":[]}""").search("IE00B03HD191").isEmpty())
    }

    private suspend fun own(name: String, symbol: String?, type: AssetType, priceAt: Long = 0) =
        dao.addAsset(AssetEntity(name = name, type = type, symbol = symbol, investedMinor = 10_000, priceAt = priceAt, lastPrice = if (priceAt > 0) 10.0 else null, units = if (priceAt > 0) 10.0 else 0.0))

    @Test fun `only what is due is asked for, and the button asks for all`() = runBlocking {
        val minute = 60_000L
        own("Fondo", "F.F", AssetType.FUND, clock - 5 * 60 * minute)
        own("Acción", "S.DE", AssetType.ETF_STOCK, clock - 6 * minute)
        own("Moneda", "C-EUR", AssetType.CRYPTO, clock - 4 * minute)
        own("Plan", null, AssetType.PENSION)
        val refresher = PortfolioRefresher(dao, ledger, client("chart/" to chart("20", "19", "EUR")), now = { clock })
        assertEquals(RefreshResult(1, 0), refresher.refresh(force = false))
        assertTrue("S.DE" in asked.single())
        assertEquals(RefreshResult(0, 0), refresher.refresh(force = false))
        assertEquals(1, asked.size)
        assertEquals(RefreshResult(3, 0), refresher.refresh(force = true))
        assertEquals(setOf(20.0, null), dao.assets().map { it.lastPrice }.toSet())
    }

    @Test fun `without anything that trades the network is not touched`() = runBlocking {
        own("Plan", null, AssetType.PENSION)
        assertEquals(RefreshResult(0, 0), PortfolioRefresher(dao, ledger, client(), now = { clock }).refresh(force = true))
        assertTrue(asked.isEmpty())
    }

    @Test fun `a failure keeps the last price and the others are updated`() = runBlocking {
        own("Uno", "BAD", AssetType.FUND, 1)
        own("Dos", "GOOD", AssetType.FUND, 1)
        val refresher = PortfolioRefresher(dao, ledger, client("chart/GOOD?" to chart("20", "19", "EUR"), "chart/BAD?" to missing), now = { clock })
        assertEquals(RefreshResult(1, 1), refresher.refresh(force = false))
        assertEquals(mapOf("Uno" to 10.0, "Dos" to 20.0), dao.assets().associate { it.name to it.lastPrice })
        val limited = PortfolioRefresher(dao, ledger, QuoteClient { _, _ -> throw TooManyRequests() }, now = { clock })
        assertEquals(2, limited.refresh(force = true).failed)
        assertFalse(limited.refreshing.value)
    }

    @Test fun `leaving the app stops it and changes nothing`() = runBlocking {
        own("Uno", "SLOW", AssetType.FUND, 1)
        val started = CompletableDeferred<Unit>()
        val refresher = PortfolioRefresher(dao, ledger, QuoteClient { _, _ -> started.complete(Unit); awaitCancellation() }, now = { clock })
        val screen = launch { refresher.refresh(force = false) }
        started.await()
        assertTrue(refresher.refreshing.value)
        screen.cancelAndJoin()
        assertFalse(refresher.refreshing.value)
        assertEquals(10.0, dao.assets().single().lastPrice)
    }
}
