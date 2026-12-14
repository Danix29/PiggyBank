package io.github.danix29.piggybank.invest

import android.util.Log
import io.github.danix29.piggybank.TAG
import io.github.danix29.piggybank.core.AssetType
import io.github.danix29.piggybank.core.Quote
import io.github.danix29.piggybank.core.isQuoteDue
import io.github.danix29.piggybank.data.AssetEntity
import io.github.danix29.piggybank.data.Ledger
import io.github.danix29.piggybank.data.PiggyDao
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** [failed] is how many prices could not be read; the last known ones stay. */
data class RefreshResult(val updated: Int, val failed: Int)

/** Runs only while the app is on screen: whoever calls it belongs to the screen and cancels it on leaving. */
class PortfolioRefresher(private val dao: PiggyDao, private val ledger: Ledger, private val client: QuoteClient, private val now: () -> Long = System::currentTimeMillis) {
    private val mutex = Mutex()
    private val mutable = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = mutable.asStateFlow()

    /** Without anything due there is no request at all. [force] is the manual button. */
    suspend fun refresh(force: Boolean): RefreshResult = mutex.withLock {
        val due = dao.assets().filter { it.symbol != null && (force || isDue(it)) }
        val symbols = due.mapTo(linkedSetOf()) { it.symbol!! }
        val isins = due.filter { it.isin != null }.associate { it.symbol!! to it.isin!! }
        if (symbols.isEmpty()) return RefreshResult(0, 0)
        mutable.value = true
        try {
            val quotes = ConcurrentHashMap<String, Quote>()
            val limited = AtomicBoolean(false)
            coroutineScope {
                symbols.map { symbol ->
                    async {
                        if (limited.get()) return@async
                        try {
                            quotes[symbol] = client.quote(symbol, isins[symbol])
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            if (e is TooManyRequests) limited.set(true)
                            Log.w(TAG, "quote failed: ${e.javaClass.simpleName}")
                        }
                    }
                }.awaitAll()
            }
            if (quotes.isNotEmpty()) ledger.applyQuotes(quotes)
            RefreshResult(quotes.size, symbols.size - quotes.size)
        } finally {
            mutable.value = false
        }
    }

    /** A plan that does trade publishes one price a day, like a fund. */
    private fun isDue(asset: AssetEntity) = isQuoteDue(if (asset.type == AssetType.PENSION) AssetType.FUND else asset.type, asset.priceAt, now())
}
