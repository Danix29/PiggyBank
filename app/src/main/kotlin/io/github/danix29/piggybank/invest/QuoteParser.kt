package io.github.danix29.piggybank.invest

import io.github.danix29.piggybank.core.AssetType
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
