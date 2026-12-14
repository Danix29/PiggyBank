package io.github.danix29.piggybank.core

import org.junit.Assert.assertEquals
import org.junit.Test

private const val MIN = 60_000L
private const val HOUR = 60 * MIN

class DeduplicatorTest {
    private fun parsed(
        source: Source, minor: Long = -150, at: Long = 0, concept: String = "CAFE EJEMPLO",
        kind: Kind = Kind.CARD, currency: String = "EUR", last4: String? = null,
    ) = Parsed(source, Money(minor, currency), concept, kind, at, cardLast4 = last4)

    private fun Parsed.entry(id: Long) = Entry(id, amount, concept, kind, at, accountId, cardLast4, setOf(source))

    private fun match(incoming: Parsed, vararg recent: Entry) = Deduplicator.match(incoming, recent.toList())

    @Test fun `bank after wallet merges`() =
        assertEquals(Match.Merge(1), match(parsed(Source.B100, at = MIN), parsed(Source.GOOGLE_WALLET).entry(1)))

    @Test fun `wallet after bank merges`() =
        assertEquals(Match.Merge(1), match(parsed(Source.GOOGLE_WALLET, at = MIN), parsed(Source.B100).entry(1)))

    @Test fun `notice with an earlier time still merges`() =
        assertEquals(Match.Merge(1), match(parsed(Source.B100, at = 0), parsed(Source.GOOGLE_WALLET, at = MIN).entry(1)))

    @Test fun `ten minutes is the inclusive limit`() {
        val wallet = parsed(Source.GOOGLE_WALLET).entry(1)
        assertEquals(Match.Merge(1), match(parsed(Source.B100, at = 10 * MIN), wallet))
        assertEquals(Match.Review(1, Reason.LATE), match(parsed(Source.B100, at = 10 * MIN + 1), wallet))
    }

    @Test fun `after seventy two hours it is a new movement`() {
        val wallet = parsed(Source.GOOGLE_WALLET).entry(1)
        assertEquals(Match.Review(1, Reason.LATE), match(parsed(Source.B100, at = 72 * HOUR), wallet))
        assertEquals(Match.New, match(parsed(Source.B100, at = 72 * HOUR + 1), wallet))
    }

    @Test fun `two equal purchases stay as two`() {
        val ledger = mutableListOf<Entry>()
        fun add(p: Parsed) {
            val m = Deduplicator.match(p, ledger)
            if (m is Match.Merge) ledger.replaceAll { if (it.id == m.id) it.copy(sources = it.sources + p.source) else it }
            else ledger.add(p.entry(ledger.size + 1L))
        }
        add(parsed(Source.GOOGLE_WALLET, at = 0))
        add(parsed(Source.GOOGLE_WALLET, at = 2 * MIN))
        add(parsed(Source.B100, at = 3 * MIN))
        add(parsed(Source.B100, at = 3 * MIN + 1))
        assertEquals(2, ledger.size)
        assertEquals(listOf(2, 2), ledger.map { it.sources.size })
    }

    @Test fun `same bank twice is two purchases`() =
        assertEquals(Match.New, match(parsed(Source.B100, at = MIN), parsed(Source.B100).entry(1)))

    @Test fun `third source joins the same payment`() {
        val both = parsed(Source.B100).entry(1).copy(sources = setOf(Source.B100, Source.GOOGLE_WALLET))
        assertEquals(Match.Merge(1), match(parsed(Source.SAMSUNG_WALLET, at = MIN), both))
    }

    @Test fun `two banks never share a payment`() =
        assertEquals(Match.New, match(parsed(Source.SANTANDER, at = MIN), parsed(Source.B100).entry(1)))

    @Test fun `different cards never merge`() = assertEquals(
        Match.New,
        match(parsed(Source.B100, at = MIN, last4 = "1111"), parsed(Source.GOOGLE_WALLET, last4 = "2222").entry(1)),
    )

    @Test fun `matching shop wins over an earlier unrelated one`() = assertEquals(
        Match.Merge(2),
        match(
            parsed(Source.B100, at = 2 * MIN, concept = "PANADERIA SOL"),
            parsed(Source.GOOGLE_WALLET, concept = "FARMACIA LUNA").entry(1),
            parsed(Source.GOOGLE_WALLET, at = MIN, concept = "Panaderia Sol 22").entry(2),
        ),
    )

    @Test fun `missing shop name still merges`() =
        assertEquals(Match.Merge(1), match(parsed(Source.B100, concept = ""), parsed(Source.GOOGLE_WALLET).entry(1)))

    @Test fun `clearly different shops ask`() = assertEquals(
        Match.Review(1, Reason.DIFFERENT_MERCHANT),
        match(parsed(Source.B100, concept = "FARMACIA LUNA"), parsed(Source.GOOGLE_WALLET).entry(1)),
    )

    @Test fun `confirmed alias merges without asking`() = assertEquals(
        Match.Merge(1),
        Deduplicator.match(
            parsed(Source.B100, concept = "HOSTELERIA NORTE SL"),
            listOf(parsed(Source.GOOGLE_WALLET).entry(1)),
            aliases = setOf(Alias.of("CAFE EJEMPLO", "Hosteleria Norte")),
        ),
    )

    @Test fun `foreign currency asks instead of counting twice`() = assertEquals(
        Match.Review(1, Reason.DIFFERENT_AMOUNT),
        match(parsed(Source.B100, minor = -742), parsed(Source.GOOGLE_WALLET, minor = -1200, currency = "JPY").entry(1)),
    )

    @Test fun `different amount at another shop is new`() = assertEquals(
        Match.New,
        match(parsed(Source.B100, minor = -999, concept = "FARMACIA LUNA"), parsed(Source.GOOGLE_WALLET).entry(1)),
    )

    @Test fun `refund does not merge with its purchase`() =
        assertEquals(Match.New, match(parsed(Source.B100, minor = 150), parsed(Source.GOOGLE_WALLET).entry(1)))

    @Test fun `bizum does not merge with a wallet payment`() = assertEquals(
        Match.New, match(parsed(Source.B100, kind = Kind.BIZUM), parsed(Source.GOOGLE_WALLET).entry(1)),
    )

    @Test fun `opposite movements across own accounts are a transfer`() {
        val out = parsed(Source.SANTANDER, minor = -5000, kind = Kind.TRANSFER).entry(1)
        fun incoming(at: Long = 0, kind: Kind = Kind.OTHER, source: Source = Source.B100) =
            parsed(source, minor = 5000, at = at, kind = kind)
        assertEquals(Match.Transfer(1), match(incoming(at = 24 * HOUR), out))
        assertEquals(Match.New, match(incoming(at = 24 * HOUR + 1), out))
        assertEquals(Match.New, match(incoming(kind = Kind.BIZUM), out))
        assertEquals(Match.New, match(incoming(source = Source.SANTANDER), out))
        assertEquals(Match.New, match(incoming(), out.copy(linked = true)))
    }

    @Test fun `reposted notice rules`() {
        assertEquals(Repost.SAME, Deduplicator.repost(0))
        assertEquals(Repost.ASK, Deduplicator.repost(59_999))
        assertEquals(Repost.NEW, Deduplicator.repost(60_000))
    }

    @Test fun `the same card allows a longer wait between wallet and bank`() {
        fun parsed(source: Source, at: Long, last4: String?) =
            Parsed(source, Money(-1_500), "CAFE SOL", Kind.CARD, at, source.accountId, last4)
        val wallet = Entry(1, Money(-1_500), "CAFE SOL", Kind.CARD, 0, null, "4321", setOf(Source.GOOGLE_WALLET))
        val twentyMinutes = 20 * 60_000L
        assertEquals(Match.Merge(1), Deduplicator.match(parsed(Source.B100, twentyMinutes, "4321"), listOf(wallet)))
        assertEquals("another card is another purchase", Match.New, Deduplicator.match(parsed(Source.B100, twentyMinutes, "9999"), listOf(wallet)))
        assertEquals(Match.Review(1, Reason.LATE), Deduplicator.match(parsed(Source.B100, twentyMinutes, null), listOf(wallet)))
    }

    @Test fun `two legs of a move between accounts of the same bank are linked`() {
        fun leg(minor: Long, concept: String, at: Long) = Parsed(Source.B100, Money(minor), concept, Kind.TRANSFER, at, "b100")
        val out = Entry(1, Money(-5_000), "Traspaso a Save", Kind.TRANSFER, 0, "b100", null, setOf(Source.B100))
        assertEquals(Match.Transfer(1), Deduplicator.match(leg(5_000, "Traspaso recibido", 2 * 60_000), listOf(out)))
        assertEquals("too late", Match.New, Deduplicator.match(leg(5_000, "Traspaso recibido", 20 * 60_000), listOf(out)))
        val plain = out.copy(concept = "Pago a Pepe")
        assertEquals("no words about moving money", Match.New, Deduplicator.match(leg(5_000, "Ingreso de Ana", 60_000), listOf(plain)))
    }
}
