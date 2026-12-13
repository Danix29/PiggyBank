package io.github.danix29.piggybank.core

import kotlin.math.abs

data class Entry(
    val id: Long,
    val amount: Money,
    val concept: String,
    val kind: Kind,
    val at: Long,
    val accountId: String?,
    val cardLast4: String?,
    val sources: Set<Source>,
    /** Already part of a transfer between own accounts. */
    val linked: Boolean = false,
)

enum class Reason { LATE, DIFFERENT_AMOUNT, DIFFERENT_MERCHANT, REPEATED }

sealed interface Match {
    data object New : Match
    data class Merge(val id: Long) : Match
    data class Review(val id: Long, val reason: Reason) : Match
    data class Transfer(val id: Long) : Match
}

enum class Repost { SAME, ASK, NEW }

object Deduplicator {
    const val MERGE_WINDOW = 10 * 60_000L
    const val TRANSFER_WINDOW = 24 * 3_600_000L
    const val REVIEW_WINDOW = 72 * 3_600_000L
    private const val REPOST_WINDOW = 60_000L

    /** O(n) over the recent entries. */
    fun match(incoming: Parsed, recent: List<Entry>, aliases: Set<Alias> = emptySet()): Match {
        val rivals = recent.filter { compatible(incoming, it) }
            .map { Candidate(it, abs(incoming.at - it.at), likeness(incoming.concept, it.concept, aliases)) }
        val equal = rivals.filter { it.entry.amount == incoming.amount }

        equal.filter { it.gap <= MERGE_WINDOW }.best()?.let {
            return if (it.likeness == Likeness.DIFFERENT) Match.Review(it.entry.id, Reason.DIFFERENT_MERCHANT)
            else Match.Merge(it.entry.id)
        }
        rivals.filter { it.gap <= MERGE_WINDOW && it.likeness == Likeness.SAME }.best()
            ?.let { return Match.Review(it.entry.id, Reason.DIFFERENT_AMOUNT) }
        equal.filter { it.gap <= REVIEW_WINDOW && it.likeness == Likeness.SAME }.minByOrNull { it.gap }
            ?.let { return Match.Review(it.entry.id, Reason.LATE) }

        return recent.filter { isOwnTransfer(incoming, it) }.minByOrNull { abs(incoming.at - it.at) }
            ?.let { Match.Transfer(it.id) } ?: Match.New
    }

    /** Same key and text; [originDelta] is the difference between the origin times of both notices. */
    fun repost(originDelta: Long): Repost = when {
        originDelta == 0L -> Repost.SAME
        abs(originDelta) < REPOST_WINDOW -> Repost.ASK
        else -> Repost.NEW
    }

    private data class Candidate(val entry: Entry, val gap: Long, val likeness: Likeness)

    /** Best shop match first, then the oldest, so equal purchases pair up one to one. */
    private fun List<Candidate>.best() = minWithOrNull(compareBy({ it.likeness }, { it.entry.at }, { it.entry.id }))

    private fun compatible(incoming: Parsed, entry: Entry): Boolean {
        val cardLike = setOf(Kind.CARD, Kind.OTHER)
        val bankAlreadyThere = !incoming.source.isWallet && entry.sources.any { !it.isWallet }
        return incoming.source !in entry.sources && !bankAlreadyThere && !entry.linked &&
            incoming.kind in cardLike && entry.kind in cardLike &&
            (incoming.amount.minor > 0) == (entry.amount.minor > 0) &&
            agree(incoming.accountId, entry.accountId) && agree(incoming.cardLast4, entry.cardLast4)
    }

    private fun agree(a: String?, b: String?) = a == null || b == null || a == b

    private fun isOwnTransfer(incoming: Parsed, entry: Entry): Boolean {
        val excluded = setOf(Kind.CARD, Kind.BIZUM)
        return incoming.accountId != null && entry.accountId != null && incoming.accountId != entry.accountId &&
            !entry.linked && incoming.kind !in excluded && entry.kind !in excluded &&
            incoming.amount.currency == entry.amount.currency && incoming.amount.minor == -entry.amount.minor &&
            abs(incoming.at - entry.at) <= TRANSFER_WINDOW
    }
}
