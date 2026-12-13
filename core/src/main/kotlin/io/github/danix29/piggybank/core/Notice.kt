package io.github.danix29.piggybank.core

enum class Source(val packageName: String, val label: String, val accountId: String?) {
    B100("es.b100.app", "B100", "b100"),
    SANTANDER("es.bancosantander.apps", "Santander", "santander"),
    REVOLUT("com.revolut.revolut", "Revolut", "revolut"),
    TRADE_REPUBLIC("de.traderepublic.app", "Trade Republic", "trade_republic"),
    MYINVESTOR("com.myinvestor.es", "MyInvestor", "myinvestor"),
    GOOGLE_WALLET("com.google.android.apps.walletnfcrel", "Google Wallet", null),
    SAMSUNG_WALLET("com.samsung.android.spay", "Samsung Wallet", null);

    val isWallet: Boolean get() = accountId == null

    companion object {
        fun fromPackage(packageName: String): Source? = entries.find { it.packageName == packageName }
    }
}

data class Notice(val source: Source, val title: String, val text: String, val postedAt: Long)

enum class Kind { CARD, BIZUM, TRANSFER, OTHER }

/** A movement read from one notice. Expenses are negative. */
data class Parsed(
    val source: Source,
    val amount: Money,
    val concept: String,
    val kind: Kind,
    val at: Long,
    val accountId: String? = source.accountId,
    val cardLast4: String? = null,
    val confident: Boolean = true,
)

sealed interface ParseResult {
    data class Movement(val parsed: Parsed) : ParseResult
    data class Ignored(val reason: String) : ParseResult
    data object Unrecognized : ParseResult
}
