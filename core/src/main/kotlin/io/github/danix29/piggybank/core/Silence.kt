package io.github.danix29.piggybank.core

private const val DAY = 86_400_000L

/** An app that used to send notices and has not for [days] days. */
data class Silent(val source: Source, val days: Int)

/**
 * The enabled apps that were heard from at least [minNotices] times and then went quiet. Wallets are left out, because
 * somebody who does not pay by phone for a month is not a sign of anything.
 */
fun silentSources(heard: Map<Source, Pair<Long, Int>>, enabled: Set<Source>, now: Long, days: Int = 21, minNotices: Int = 3): List<Silent> =
    heard.mapNotNull { (source, seen) ->
        val (last, total) = seen
        val quiet = (now - last) / DAY
        if (source in enabled && !source.isWallet && total >= minNotices && now >= last && quiet >= days) Silent(source, quiet.toInt()) else null
    }.sortedByDescending { it.days }
