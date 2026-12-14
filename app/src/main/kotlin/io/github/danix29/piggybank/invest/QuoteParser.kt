package io.github.danix29.piggybank.invest

import io.github.danix29.piggybank.core.AssetType
import io.github.danix29.piggybank.core.DayPrice
import io.github.danix29.piggybank.core.isPrice
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One result of a search. [symbol] is what identifies it when asking for its price. */
data class Found(val symbol: String, val name: String, val type: AssetType, val market: String)

/** Price in the currency it trades in, before converting it. */
data class MarketPrice(val price: Double, val previous: Double?, val currency: String)

/** Reads the public answers of Yahoo Finance and Financial Times. Anything unexpected is an absent result, never a wrong price. */
internal object QuoteParser {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    @Serializable private data class Search(val quotes: List<Item> = emptyList())
    @Serializable private data class Item(val symbol: String? = null, val longname: String? = null, val shortname: String? = null, val quoteType: String? = null, val exchDisp: String? = null)
    @Serializable private data class Reply(val chart: Chart)
    @Serializable private data class Chart(val result: List<Result>? = null)
    @Serializable private data class Result(val meta: Meta)
    @Serializable private data class Meta(val regularMarketPrice: Double? = null, val chartPreviousClose: Double? = null, val currency: String? = null)

    @Serializable private data class Series(val chart: SeriesChart)
    @Serializable private data class SeriesChart(val result: List<SeriesResult>? = null)
    @Serializable private data class SeriesResult(val meta: Meta, val timestamp: List<Long>? = null, val indicators: Indicators? = null)
    @Serializable private data class Indicators(val quote: List<Closes> = emptyList())
    @Serializable private data class Closes(val close: List<Double?> = emptyList())

    private val types = mapOf(
        "MUTUALFUND" to AssetType.FUND, "ETF" to AssetType.ETF_STOCK, "EQUITY" to AssetType.ETF_STOCK, "CRYPTOCURRENCY" to AssetType.CRYPTO,
    )
    private val symbolShape = Regex("[A-Za-z0-9.^=_-]{1,32}")

    fun isSymbol(text: String): Boolean = symbolShape.matches(text)

    fun search(text: String): List<Found> = runCatching { json.decodeFromString<Search>(text).quotes }.getOrDefault(emptyList()).mapNotNull {
        val type = types[it.quoteType] ?: return@mapNotNull null
        val symbol = it.symbol?.takeIf(::isSymbol) ?: return@mapNotNull null
        Found(symbol, (it.longname ?: it.shortname ?: symbol).trim().take(MAX_NAME), type, it.exchDisp.orEmpty().take(MAX_NAME))
    }

    /** Asked for a single day, so the previous close is the one of yesterday. */
    fun chart(text: String): MarketPrice? {
        val meta = runCatching { json.decodeFromString<Reply>(text).chart.result?.firstOrNull()?.meta }.getOrNull() ?: return null
        val price = meta.regularMarketPrice?.takeIf(::isPrice) ?: return null
        return whole(price, meta.chartPreviousClose?.takeIf(::isPrice), meta.currency ?: return null)
    }

    /** Closes by day, in the currency it trades in, with that currency. Holes and nonsense are dropped. */
    fun history(text: String): Pair<List<DayPrice>, String>? {
        val result = runCatching { json.decodeFromString<Series>(text).chart.result?.firstOrNull() }.getOrNull() ?: return null
        val closes = result.indicators?.quote?.firstOrNull()?.close ?: return null
        val times = result.timestamp ?: return null
        val unit = whole(1.0, null, result.meta.currency ?: return null) ?: return null
        val scale = if (hundredths.containsKey(result.meta.currency)) 0.01 else 1.0
        val points = times.zip(closes).mapNotNull { (t, close) -> close?.takeIf(::isPrice)?.let { DayPrice(t / 86_400, it * scale) } }
        return points.takeIf { it.isNotEmpty() }?.let { it to unit.currency }
    }

    /** One row of Stooq's CSV: symbol, date, time, open, high, low, close, volume. A missing quote says N/D. */
    fun stooq(csv: String): MarketPrice? {
        val rows = csv.lines().filter { it.isNotBlank() }
        val header = rows.firstOrNull()?.split(',') ?: return null
        val row = rows.getOrNull(1)?.split(',') ?: return null
        val close = header.indexOf("Close").takeIf { it >= 0 }?.let { row.getOrNull(it) }?.toDoubleOrNull()?.takeIf(::isPrice) ?: return null
        val open = header.indexOf("Open").takeIf { it >= 0 }?.let { row.getOrNull(it) }?.toDoubleOrNull()?.takeIf(::isPrice)
        return MarketPrice(close, open, "USD")
    }

    @Serializable private data class Gecko(val eur: Double? = null, val eur_24h_change: Double? = null)

    private val geckoIds = mapOf(
        "BTC" to "bitcoin", "ETH" to "ethereum", "LTC" to "litecoin", "SOL" to "solana", "ADA" to "cardano", "XRP" to "ripple",
        "DOGE" to "dogecoin", "DOT" to "polkadot", "BNB" to "binancecoin", "LINK" to "chainlink",
    )

    /** The CoinGecko id of a Yahoo crypto symbol such as BTC-EUR, or null if it is not one of the known ones. */
    fun geckoId(symbol: String): String? = geckoIds[symbol.substringBefore('-').uppercase()]

    fun gecko(text: String, id: String): MarketPrice? {
        val item = runCatching { json.decodeFromString<Map<String, Gecko>>(text)[id] }.getOrNull() ?: return null
        val price = item.eur?.takeIf(::isPrice) ?: return null
        return MarketPrice(price, item.eur_24h_change?.takeIf { it > -100 }?.let { price / (1 + it / 100) }, "EUR")
    }

    /** London, Johannesburg and Tel Aviv quote in hundredths of their currency. */
    private val hundredths = mapOf("GBp" to "GBP", "GBX" to "GBP", "ZAc" to "ZAR", "ILA" to "ILS")

    private fun whole(price: Double, previous: Double?, currency: String): MarketPrice? {
        hundredths[currency]?.let { return MarketPrice(price / 100, previous?.div(100), it) }
        return if (currency.length == 3 && currency.all { it in 'A'..'Z' }) MarketPrice(price, previous, currency) else null
    }

    private val ftPrice = Regex("""Price \(EUR\)</span><span class="mod-ui-data-list__value">([\d,]+(?:\.\d+)?)<""")
    private val ftChange = Regex("""Today.{1,6}s Change</span><span class="mod-ui-data-list__value">.{0,200}?/ ([+-]?\d+(?:\.\d+)?)%""")
    private val ftName = Regex("""<h1[^>]{0,200}tearsheet-overview__header__name[^>]{0,200}>([^<]{1,200})</h1>""")

    fun ftPrice(html: String): MarketPrice? {
        val price = ftPrice.find(html)?.groupValues?.get(1)?.replace(",", "")?.toDoubleOrNull()?.takeIf(::isPrice) ?: return null
        val change = ftChange.find(html)?.groupValues?.get(1)?.toDoubleOrNull()?.takeIf { it > -100 }
        return MarketPrice(price, change?.let { price / (1 + it / 100) }, "EUR")
    }

    fun ftName(html: String): String? = ftName.find(html)?.groupValues?.get(1)?.replace("&amp;", "&")?.replace("&#39;", "'")?.trim()?.take(MAX_NAME)

    private const val MAX_NAME = 80
}
