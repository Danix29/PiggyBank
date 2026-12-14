package io.github.danix29.piggybank.core

enum class Source(val packageName: String, val label: String, val accountId: String?) {
    B100("es.b100.app", "B100", "b100"),
    SANTANDER("es.bancosantander.apps", "Santander", "santander"),
    REVOLUT("com.revolut.revolut", "Revolut", "revolut"),
    TRADE_REPUBLIC("de.traderepublic.app", "Trade Republic", "trade_republic"),
    MYINVESTOR("com.myinvestor.es", "MyInvestor", "myinvestor"),
    GOOGLE_WALLET("com.google.android.apps.walletnfcrel", "Google Wallet", null),
    SAMSUNG_WALLET("com.samsung.android.spay", "Samsung Wallet", null),

    // Package names taken from their store listings. The wording of their notices has not been seen yet, so a first
    // notice is read in a generic way and flagged for review when its direction is unclear.
    BBVA("com.bbva.bbvacontigo", "BBVA", "bbva"),
    CAIXABANK("es.lacaixa.mobile.android.newwapicon", "CaixaBank", "caixabank"),
    ING("www.ingdirect.nativeframe", "ING", "ing"),
    OPENBANK("es.openbank.mobile", "Openbank", "openbank"),
    N26("de.number26.android", "N26", "n26"),
    WISE("com.transferwise.android", "Wise", "wise"),
    PAYPAL("com.paypal.android.p2pmobile", "PayPal", "paypal");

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
    /** A hold, like the one a petrol station or a hotel puts on the card. The final charge replaces it. */
    val provisional: Boolean = false,
)

sealed interface ParseResult {
    data class Movement(val parsed: Parsed) : ParseResult
    data class Ignored(val reason: String) : ParseResult
    data object Unrecognized : ParseResult
}
