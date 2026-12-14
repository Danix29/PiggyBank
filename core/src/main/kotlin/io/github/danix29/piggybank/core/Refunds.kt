package io.github.danix29.piggybank.core

import kotlin.math.abs

/** A past purchase, and how much of it was already given back. */
data class Purchase(val id: Long, val concept: String, val amountMinor: Long, val accountId: String?, val at: Long, val refundedMinor: Long = 0)

private const val REFUND_WINDOW = 90L * 86_400_000

/**
 * The purchase a refund gives money back for: the latest one in the same shop and account that still has that much left.
 * A partial refund is fine, and so are several of them for the same purchase.
 */
fun matchRefund(incoming: Parsed, past: List<Purchase>, aliases: Set<Alias> = emptySet()): Long? {
    if (incoming.amount.minor <= 0 || incoming.kind !in setOf(Kind.CARD, Kind.OTHER) || incoming.amount.currency != "EUR") return null
    return past.filter {
        it.amountMinor < 0 && it.at <= incoming.at && incoming.at - it.at <= REFUND_WINDOW &&
            (incoming.accountId == null || it.accountId == null || incoming.accountId == it.accountId) &&
            incoming.amount.minor <= abs(it.amountMinor) - it.refundedMinor && likeness(incoming.concept, it.concept, aliases) == Likeness.SAME
    }.maxByOrNull { it.at }?.id
}
