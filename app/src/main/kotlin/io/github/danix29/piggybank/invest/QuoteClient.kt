package io.github.danix29.piggybank.invest

import io.github.danix29.piggybank.core.AssetType
import io.github.danix29.piggybank.core.DayPrice
import io.github.danix29.piggybank.core.Quote
import io.github.danix29.piggybank.core.isIsin
import io.github.danix29.piggybank.core.isPrice
import io.github.danix29.piggybank.update.readLimited
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

class QuoteUnavailable(message: String) : IOException(message)

/** The server asks to slow down, so there is no point in trying the rest. */
class TooManyRequests : IOException("status 429")

typealias Fetch = suspend (url: String, limit: Long) -> String

/**
 * Public prices without keys or accounts. The only thing that leaves the phone is the symbol or ISIN being asked for,
 * never units, amounts nor anything about the user.
 */
class QuoteClient(private val now: () -> Long = System::currentTimeMillis, private val fetch: Fetch = ::download) {
    private class Rate(val value: Double, val at: Long)

    private val rates = ConcurrentHashMap<String, Rate>()

    fun clear() = rates.clear()

    suspend fun search(text: String): List<Found> {
        val wanted = text.trim().take(MAX_QUERY)
        if (wanted.length < 2) return emptyList()
        val isin = wanted.uppercase().takeIf(::isIsin)
        val found = QuoteParser.search(fetch("$YAHOO/v1/finance/search?q=${encode(isin ?: wanted)}&quotesCount=8&newsCount=0", MAX_JSON))
        if (found.isNotEmpty() || isin == null) return found
        val page = try { fetch(ftUrl(isin), MAX_PAGE) } catch (_: QuoteUnavailable) { return emptyList() }
        if (QuoteParser.ftPrice(page) == null) return emptyList()
        return listOf(Found(FT + isin, QuoteParser.ftName(page) ?: isin, AssetType.FUND, "Financial Times"))
    }

    /** Price in euros. If the first source fails, the others are tried; only then is it an error. */
    suspend fun quote(symbol: String, isin: String? = null): Quote {
        val market = try {
            read(symbol)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: IOException) {
            fallback(symbol, isin) ?: throw e
        }
        val price = market.price * if (market.currency == EUR) 1.0 else rate(market.currency)
        if (!isPrice(price)) throw QuoteUnavailable("no price")
        return Quote(price, market.previous?.let { (market.price / it - 1) * 100 }?.takeIf { it.isFinite() }, market.currency)
    }

    /** The second opinion: the FT for funds with an ISIN, CoinGecko for the known coins, Stooq for plain tickers. */
    private suspend fun fallback(symbol: String, isin: String?): MarketPrice? {
        suspend fun attempt(block: suspend () -> MarketPrice?): MarketPrice? = try {
            block()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: IOException) {
            null
        }
        isin?.takeIf(::isIsin)?.let { code -> attempt { QuoteParser.ftPrice(fetch(ftUrl(code), MAX_PAGE)) }?.let { return it } }
        QuoteParser.geckoId(symbol)?.takeIf { symbol.endsWith("-EUR", true) || symbol.endsWith("-USD", true) }?.let { id ->
            attempt { QuoteParser.gecko(fetch("$GECKO/simple/price?ids=$id&vs_currencies=eur&include_24hr_change=true", MAX_JSON), id) }?.let { return it }
        }
        if (usSymbol.matches(symbol)) return attempt { QuoteParser.stooq(fetch("$STOOQ/q/l/?s=${symbol.lowercase()}.us&f=sd2t2ohlcv&h&e=csv", MAX_JSON)) }
        return null
    }

    /** Weekly closes in euros, for contributions made in the past and for comparing with an index. */
    suspend fun history(symbol: String): List<DayPrice> {
        if (!QuoteParser.isSymbol(symbol) || symbol.startsWith(FT)) throw QuoteUnavailable("no history")
        val (points, currency) = QuoteParser.history(fetch("$YAHOO/v8/finance/chart/${encode(symbol)}?interval=1wk&range=max", MAX_HISTORY)) ?: throw QuoteUnavailable("no history")
        val factor = if (currency == EUR) 1.0 else rate(currency)
        return points.map { it.copy(price = it.price * factor) }
    }

    private suspend fun read(symbol: String): MarketPrice {
        val isin = symbol.removePrefix(FT).takeIf { symbol.startsWith(FT) && isIsin(it) }
        if (isin == null && !QuoteParser.isSymbol(symbol)) throw QuoteUnavailable("bad symbol")
        val price = if (isin != null) QuoteParser.ftPrice(fetch(ftUrl(isin), MAX_PAGE))
        else QuoteParser.chart(fetch("$YAHOO/v8/finance/chart/${encode(symbol)}?interval=1d&range=1d", MAX_JSON))
        return price ?: throw QuoteUnavailable("no price")
    }

    private suspend fun rate(currency: String): Double {
        rates[currency]?.let { if (now() - it.at in 0 until RATE_LIFE) return it.value }
        val rate = read("${currency}EUR=X")
        if (rate.currency != EUR) throw QuoteUnavailable("no rate")
        rates[currency] = Rate(rate.price, now())
        return rate.price
    }

    /** Euros for one unit of [currency], from the rates kept for an hour. Null when it cannot be known. */
    suspend fun euroRate(currency: String): Double? = try {
        if (currency == EUR) 1.0 else rate(currency)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun ftUrl(isin: String) = "https://markets.ft.com/data/funds/tearsheet/summary?s=$isin:EUR"
    private fun encode(text: String) = URLEncoder.encode(text, "UTF-8").replace("+", "%20")

    private companion object {
        const val YAHOO = "https://query1.finance.yahoo.com"
        const val FT = "FT:"
        const val EUR = "EUR"
        const val GECKO = "https://api.coingecko.com/api/v3"
        const val STOOQ = "https://stooq.com"
        const val MAX_HISTORY = 256L * 1024
        const val RATE_LIFE = 3_600_000L
        const val MAX_QUERY = 60
        const val MAX_JSON = 64L * 1024
        const val MAX_PAGE = 512L * 1024
    }
}

private const val TIMEOUT = 10_000
private val usSymbol = Regex("[A-Za-z]{1,5}")
private val threeAtOnce = Dispatchers.IO.limitedParallelism(3)

/** Cancelling closes the connection, so leaving the app does not wait for an answer. */
private suspend fun download(url: String, limit: Long): String {
    require(url.startsWith("https://"))
    return withContext(threeAtOnce) {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = TIMEOUT
        connection.readTimeout = TIMEOUT
        connection.useCaches = false
        // A missing page redirects to a search, which is of no use here.
        connection.instanceFollowRedirects = false
        // The one of the system tells the model of the phone.
        connection.setRequestProperty("User-Agent", "Mozilla/5.0")
        coroutineScope {
            val closer = launch(Dispatchers.IO) { try { awaitCancellation() } finally { connection.disconnect() } }
            try {
                when (val code = connection.responseCode) {
                    HttpURLConnection.HTTP_OK -> connection.inputStream.use { it.readLimited(limit).decodeToString() }
                    429 -> throw TooManyRequests()
                    in 300..499 -> throw QuoteUnavailable("status $code")
                    else -> throw IOException("status $code")
                }
            } finally {
                closer.cancel()
            }
        }
    }
}
