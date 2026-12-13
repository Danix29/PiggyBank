package io.github.danix29.piggybank.core

/** Reads Spanish bank and wallet notices. Unknown wording is kept but flagged as not confident. */
object NoticeParser {
    private val rejected = Regex(
        """deneg|rechaz|declin|no se ha podido|sin fondos|cancelad|codigo|verificacion|\botp\b|""" +
            """\bautoriza\b|\bautorizar\b|\bconfirma\b|\bconfirmar\b""",
    )
    private val advert = Regex("""consigue|invita|sorteo|promocion|\boferta|\bgana\b|hasta \d+""")

    private val refund = Regex("""devolucion|devuelto|reembolso|anulacion""")
    private val purchase = Regex("""\bcompra\b|has pagado|\bpago (?:de|en|con)\b|\bpagaste\b""")
    private val income = Regex(
        """(?:te|le) ha enviado|recibid|has recibido|\bingreso\b|\babono\b|\bnomina\b|te han (?:enviado|ingresado)""",
    )
    private val expense = Regex(
        """\bcompra\b|\bpago\b|\bpagad|\bcargo\b|\bcargad|\brecibo\b|enviado|\benviada\b|\bretirada\b|""" +
            """\badeudo\b|domiciliacion|transferencia (?:emitida|realizada)""",
    )

    private val balanceBefore = Regex("""(?:saldo|disponible|limite)[^\d]{0,20}$""")
    private val last4 = Regex("""(?:[*•·]+|x{2,}|terminada en|acabada en|tarjeta)\s*[*•·]*\s?\d{0,4}(\d{4})\b""", RegexOption.IGNORE_CASE)
    private val genericTitle = Regex(
        """wallet|google pay|samsung pay|b100|santander|revolut|trade republic|myinvestor|bizum|""" +
            """\bcompra\b|\bpago\b|notificacion|\baviso\b|movimiento|transferencia|tarjeta""",
    )

    private const val END = """(?=\s+con\s|\s+el\s+\d|\s+por\s|\s+mediante\s|\s+tarjeta|\.\s|,\s|\.?$)"""
    private val bizumReceived = Regex("""(?:bizum:?\s*)?(.+?)\s+(?:te|le) ha enviado.*?(?:\s+por\s+(.+?))?\.?$""", RegexOption.IGNORE_CASE)
    private val bizumSent = Regex("""enviado.*?\sa\s+(.+?)(?:\s+por\s+(.+?))?\.?$""", RegexOption.IGNORE_CASE)
    private val place = Regex("""\sen\s+(.+?)$END""", RegexOption.IGNORE_CASE)
    private val party = Regex("""^\s*(?:de|a|desde|para)\s+(.+?)$END""", RegexOption.IGNORE_CASE)
    private val debit = Regex("""recibo de\s+(.+?)$END""", RegexOption.IGNORE_CASE)

    fun parse(notice: Notice): ParseResult {
        val text = notice.text.trim()
        val folded = text.folded()
        val all = "${notice.title} $text".folded()
        if (rejected.containsMatchIn(all)) return ParseResult.Ignored("not completed")

        val sign = direction(folded) ?: direction(notice.title.folded()).takeUnless { notice.source.isWallet }
        if (sign == null && advert.containsMatchIn(all)) return ParseResult.Ignored("advert")

        val (range, money) = AmountParser.locate(text).firstOrNull { (range, _) ->
            !balanceBefore.containsMatchIn(text.take(range.first).folded())
        } ?: return ParseResult.Unrecognized
        if (money.minor == 0L) return ParseResult.Ignored("zero amount")

        val explicitSign = text.substring(range).any { it == '-' || it == '−' || it == '+' }
        val positive = when {
            sign != null -> sign > 0
            explicitSign -> money.minor > 0
            else -> false
        }
        val magnitude = kotlin.math.abs(money.minor)
        val kind = kindOf(notice.source, all)
        return ParseResult.Movement(
            Parsed(
                source = notice.source,
                amount = money.copy(minor = if (positive) magnitude else -magnitude),
                concept = conceptOf(notice, text, range, kind, positive),
                kind = kind,
                at = notice.postedAt,
                cardLast4 = last4.find(text)?.groupValues?.get(1),
                confident = sign != null || explicitSign || notice.source.isWallet,
            ),
        )
    }

    /** Purchases are checked before income words, which may be part of a shop name. */
    private fun direction(folded: String): Int? = when {
        refund.containsMatchIn(folded) -> 1
        purchase.containsMatchIn(folded) -> -1
        income.containsMatchIn(folded) -> 1
        expense.containsMatchIn(folded) -> -1
        else -> null
    }

    private fun kindOf(source: Source, all: String): Kind = when {
        source.isWallet -> Kind.CARD
        "bizum" in all -> Kind.BIZUM
        "transferencia" in all || "nomina" in all || "traspaso" in all -> Kind.TRANSFER
        purchase.containsMatchIn(all) || refund.containsMatchIn(all) || "tarjeta" in all -> Kind.CARD
        else -> Kind.OTHER
    }

    private fun conceptOf(notice: Notice, text: String, amount: IntRange, kind: Kind, positive: Boolean): String {
        if (kind == Kind.BIZUM) {
            val match = (if (positive) bizumReceived else bizumSent).find(text)
            val who = match?.groupValues?.get(1)?.trim().orEmpty()
            val reason = match?.groupValues?.get(2)?.trim().orEmpty()
            val head = if (positive) "Bizum de" else "Bizum a"
            return if (who.isEmpty()) "Bizum" else "$head $who" + if (reason.isEmpty()) "" else " - $reason"
        }
        val title = notice.title.trim().takeUnless { it.isEmpty() || genericTitle.containsMatchIn(it.folded()) }
        if (notice.source.isWallet && title != null) return title
        val after = text.substring(amount.last + 1)
        val found = place.find(text) ?: debit.find(text) ?: party.find(after)
        return found?.groupValues?.get(1)?.trim()?.trimEnd('.') ?: title.orEmpty()
    }
}
