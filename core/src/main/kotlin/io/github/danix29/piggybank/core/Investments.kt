package io.github.danix29.piggybank.core

import kotlin.math.abs
import kotlin.math.roundToLong

/** [refreshMs] is how long a price stays good enough. A fund only publishes one a day. */
enum class AssetType(val label: String, val refreshMs: Long) {
    FUND("Fondo indexado", 6 * 3_600_000L),
    ETF_STOCK("ETF / Acción", 5 * 60_000L),
    CRYPTO("Criptomoneda", 5 * 60_000L),
    PENSION("Plan / Seguro", Long.MAX_VALUE),
}

/** Price of one unit in euros. [currency] is the one it trades in. */
data class Quote(val price: Double, val dayChangePct: Double?, val currency: String = "EUR")

/** What is owned of one asset. Prices are in euros and may be missing; amounts are in cents. */
data class Holding(
    val type: AssetType,
    val symbol: String?,
    val units: Double,
    val investedMinor: Long,
    val price: Double? = null,
    val dayChangePct: Double? = null,
    val manualValueMinor: Long? = null,
) {
    private val quoted: Boolean get() = symbol != null && isPrice(price) && units > 0

    val currentValueMinor: Long
        get() = if (quoted) cents(units * price!!) else manualValueMinor ?: investedMinor

    /** Null when nobody knows what was paid for it, because then everything would look like a gain. */
    val gainMinor: Long? get() = if (investedMinor > 0) currentValueMinor - investedMinor else null
    val gainPct: Double? get() = gainMinor?.let { it * 100.0 / investedMinor }

    val dayChangeMinor: Long?
        get() = if (quoted) dayChangePct?.takeIf { it > -100 }?.let { (currentValueMinor * it / (100 + it)).roundToLong() } else null
}

data class Portfolio(
    val valueMinor: Long,
    val investedMinor: Long,
    /** Only over the assets whose cost is known. */
    val gainMinor: Long?,
    val gainPct: Double?,
    val dayChangeMinor: Long?,
)

fun portfolioOf(holdings: List<Holding>): Portfolio {
    val known = holdings.filter { it.gainMinor != null }
    val cost = known.sumOf { it.investedMinor }
    val gain = known.sumOf { it.gainMinor!! }.takeIf { known.isNotEmpty() }
    return Portfolio(
        valueMinor = holdings.sumOf { it.currentValueMinor },
        investedMinor = holdings.sumOf { it.investedMinor },
        gainMinor = gain, gainPct = gain?.let { it * 100.0 / cost },
        dayChangeMinor = holdings.mapNotNull { it.dayChangeMinor }.takeIf { it.isNotEmpty() }?.sum(),
    )
}

fun netWorth(balances: Map<String, Long>, portfolio: Portfolio): Long = balances.values.sum() + portfolio.valueMinor

fun isPrice(value: Double?): Boolean = value != null && value.isFinite() && value > 0

/** Units bought with [contributedMinor] at [price], or sold when it is negative. Null without a usable price. */
fun estimateUnits(contributedMinor: Long, price: Double?): Double? = if (isPrice(price)) contributedMinor / 100.0 / price!! else null

private fun cents(euros: Double): Long = (euros * 100).takeIf { it.isFinite() }?.roundToLong() ?: 0

/** A clock moved back does not leave a price frozen. */
fun isQuoteDue(type: AssetType, priceAt: Long, now: Long): Boolean = now < priceAt || now - priceAt >= type.refreshMs

private val isinShape = Regex("""\b[A-Z]{2}[A-Z0-9]{9}\d\b""")

/** The check digit tells an ISIN from any reference of twelve characters. */
fun isIsin(text: String): Boolean {
    if (!isinShape.matches(text)) return false
    val digits = text.map { it.digitToInt(36).toString() }.joinToString("")
    return digits.reversed().mapIndexed { i, c ->
        val digit = c.digitToInt() * if (i % 2 == 1) 2 else 1
        digit / 10 + digit % 10
    }.sum() % 10 == 0
}

fun findIsin(text: String): String? = isinShape.findAll(text.uppercase()).map { it.value }.firstOrNull(::isIsin)

/** What identifies an asset when a contribution arrives. */
data class AssetName(val id: Long, val name: String, val isin: String?, val accountId: String?)

/** [assetId] is the one the user chose for that shop and account. */
data class AssetRule(val accountId: String, val merchantKey: String, val assetId: Long)

/**
 * The ISIN goes first because it cannot be wrong, while many funds share the same wording.
 * Then what the user chose before, and last the only asset of the account with that name.
 */
fun matchAsset(concept: String, accountId: String?, assets: List<AssetName>, rules: List<AssetRule>): Long? {
    findIsin(concept)?.let { isin ->
        // Two portfolios may hold the same fund.
        val same = assets.filter { it.isin == isin }
        return (same.firstOrNull { it.accountId == accountId } ?: same.firstOrNull())?.id
    }
    val key = merchantKey(concept)
    val own = rules.filter { it.accountId == accountId.orEmpty() }.associate { it.merchantKey to it.assetId }
    // As with the categories, a shorter name of the same shop is enough.
    if (key.isNotEmpty()) ruleInCharge(own.keys, key)?.let { return own.getValue(it) }
    return assets.filter { accountId != null && it.accountId == accountId && likeness(it.name, concept) == Likeness.SAME }.singleOrNull()?.id
}

/** Accepts "0,004512" and "12.3456": a single separator is always the decimal one. Null unless it is a positive number. */
fun parseUnits(text: String): Double? {
    val clean = text.trim().replace(" ", "")
    if (clean.isEmpty() || clean.any { !it.isDigit() && it != ',' && it != '.' }) return null
    val decimal = clean.indexOfLast { it == ',' || it == '.' }
    val mark = clean.getOrNull(decimal)
    if (mark != null && clean.count { it == mark } > 1) return null
    val normal = if (mark == null) clean else clean.take(decimal).filter(Char::isDigit) + "." + clean.drop(decimal + 1)
    return normal.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 && abs(it) < 1e12 }
}
