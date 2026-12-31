package io.github.danix29.piggybank.core

/** Reads Spanish bank and wallet notices. Unknown wording is kept but flagged as not confident. */
object NoticeParser {
    private val rejected = Regex(
        """deneg|rechaz|declin|no se ha podido|sin fondos|cancelad|codigo|verificacion|\botp\b|""" +
            """\bautoriza\b|\bautorizar\b|\bconfirma\b|\bconfirmar\b|no autorizad|fallid|insuficiente|bloquead|""" +
            """no realizada|no completad|expirad|revertid|reverted|declined|cancelled|failed|""" +
            """no ha sido posible|ha fallado|error en el pago|importe excede""",
    )
    private val hold = Regex("""retencion|retenid|retenci|preautoriz|autorizacion previa|reserva de fondos|bloqueo temporal|fianza""")
    private val fee = Regex("""\bcomision|cuota de mantenimiento|mantenimiento de cuenta|cuota de tarjeta""")
    private val interest = Regex("""\binteres(?:es)?\b|\brendimiento""")
    private val creditWords = Regex("""abono|a tu favor|liquidacion|has recibido|ingresad""")
    private val converted = Regex("""equivalen|equivale|cambio|convert|que son|aproximadamente|≈|\(""")
    private val advert = Regex("""consigue|invita|sorteo|promocion|\boferta|\bgana\b|hasta \d+""")

    private val refund = Regex("""devolucion|devuelto|reembolso|anulacion""")
    private val purchase = Regex("""\bcompra\b|has pagado|\bpago (?:de|en|con)\b|\bpagaste\b""")
    private val income = Regex(
        """(?:te|le) ha enviado|recibid|has recibido|\bingreso\b|\babono\b|\bnomina\b|te han (?:enviado|ingresado)|traspaso recibid|traspaso de entrada""",
    )
    private val expense = Regex(
        """\bcompra\b|\bpago\b|\bpagad|\bcargo\b|\bcargad|\brecibo\b|enviado|\benviada\b|\bretirada\b|""" +
            """\badeudo\b|domiciliacion|transferencia (?:emitida|realizada)|\btraspaso a\b|traspaso (?:emitid|enviad|realizad)""",
    )

    private val balanceBefore = Regex("""(?:saldo|disponible|limite)[^\d]{0,20}$""")
    private val last4 = Regex("""(?:[*•·]+|x{2,}|terminada en|acabada en|tarjeta)\s*[*•·]*\s?\d{0,4}(\d{4})\b""", RegexOption.IGNORE_CASE)
    private val genericTitle = Regex(
        """wallet|google pay|samsung pay|b100|santander|revolut|trade republic|myinvestor|bizum|""" +
            """\bcompra\b|\bpago\b|notificacion|\baviso\b|movimiento|transferencia|tarjeta""",
    )

    private const val END = """(?=\s+con\s|\s+el\s+\d|\s+por\s|\s+mediante\s|\s+tarjeta|\s+\(|\.\s|,\s|\.?$)"""
    private val bizumReceived = Regex("""(?:bizum:?\s*)?(.+?)\s+(?:te|le) ha enviado.*?(?:\s+por\s+(.+?))?\.?$""", RegexOption.IGNORE_CASE)
    private val bizumSent = Regex("""enviado.*?\sa\s+(.+?)(?:\s+por\s+(.+?))?\.?$""", RegexOption.IGNORE_CASE)
    // "Has recibido un Bizum de ANA de 10,00 € Concepto: cena" and its sibling for payments.
    private val bizumReceivedLong = Regex("""bizum (?:recibido )?de\s+(.+?)\s*(?::|,|\sde\s+[-+\d]|\spor\s+[-+\d]|\.\s|$)""", RegexOption.IGNORE_CASE)
    private val bizumSentLong = Regex("""bizum (?:enviado )?(?:de [-+\d.,\s€a-zA-Z]{1,14}?\s)?a\s+(.+?)\s*(?::|,|\.\s|\sconcepto|\spor\s|$)""", RegexOption.IGNORE_CASE)
    private val bizumReason = Regex("""concepto:?\s*(.+?)\.?$""", RegexOption.IGNORE_CASE)
    private val place = Regex("""\sen\s+(.+?)$END""", RegexOption.IGNORE_CASE)
    private val party = Regex("""^\s*(?:de|a|desde|para)\s+(.+?)$END""", RegexOption.IGNORE_CASE)
    private val debit = Regex("""recibo de\s+(.+?)$END""", RegexOption.IGNORE_CASE)
    /** "en tu cuenta 0000-**-0000" says where the money landed, not who it came from, and is not kept. */
    private val ownAccount = Regex("""^(?:tu|su|la) cuenta\b""", RegexOption.IGNORE_CASE)
    private val intoOwnAccount = Regex("""\s+en (?:tu|su|la) cuenta\b.*$""", RegexOption.IGNORE_CASE)
    private val maskedAccount = Regex("""^(?:tu|su|la) cuenta [\d*-]*\*""", RegexOption.IGNORE_CASE)
    private val transferReason = Regex("""concepto(?: de)?:?\s*["“«']?(.+?)["”»']?\.?$""", RegexOption.IGNORE_CASE)

    /** For concepts stored before the own account stopped being taken as one; null if [concept] is fine. */
    fun repairedConcept(concept: String): String? =
        if (!maskedAccount.containsMatchIn(concept)) null else transferReason.find(concept)?.groupValues?.get(1)?.trim() ?: "Transferencia"

    fun parse(notice: Notice): ParseResult {
        val text = notice.text.trim()
        val folded = text.folded()
        val all = "${notice.title} $text".folded()
        if (rejected.containsMatchIn(all)) return ParseResult.Ignored("not completed")

        val sign = direction(folded) ?: direction(notice.title.folded()).takeUnless { notice.source.isWallet }
        if (sign == null && advert.containsMatchIn(all)) return ParseResult.Ignored("advert")

        val found = AmountParser.locate(text).filter { (range, _) -> !balanceBefore.containsMatchIn(text.take(range.first).folded()) }
        val (range, first) = found.firstOrNull() ?: return ParseResult.Unrecognized
        // A payment in another currency often says what it came to in euros: that is the figure that counts.
        val money = if (first.currency == "EUR") first else found.firstOrNull { (other, value) ->
            value.currency == "EUR" && other.first > range.last && converted.containsMatchIn(text.substring(range.last + 1, other.last + 1).folded())
        }?.second ?: first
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
                provisional = hold.containsMatchIn(all),
            ),
        )
    }

    /** Purchases are checked before income words, which may be part of a shop name. */
    private fun direction(folded: String): Int? = when {
        interest.containsMatchIn(folded) && !fee.containsMatchIn(folded) -> if (creditWords.containsMatchIn(folded)) 1 else -1
        fee.containsMatchIn(folded) -> -1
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
        val folded = "${notice.title} $text".folded()
        if (kind != Kind.BIZUM && fee.containsMatchIn(folded)) return "Comisión bancaria"
        if (kind != Kind.BIZUM && interest.containsMatchIn(folded)) return "Intereses"
        if (kind == Kind.BIZUM) {
            val match = (if (positive) bizumReceived else bizumSent).find(text)
            val long = (if (positive) bizumReceivedLong else bizumSentLong).find(text)
            // With "Concepto:" the long wording is the exact one; the old one would take the concept as part of the name.
            val primary = if ("concepto" in folded) long ?: match else match ?: long
            val who = primary?.groupValues?.get(1)?.trim(' ', ',', ':').orEmpty()
            val reason = (bizumReason.find(text)?.groupValues?.get(1) ?: match?.groupValues?.get(2)?.takeIf { it.isNotBlank() })?.trim().orEmpty()
            val head = if (positive) "Bizum de" else "Bizum a"
            return if (who.isEmpty()) "Bizum" else "$head $who" + if (reason.isEmpty()) "" else " - $reason"
        }
        val title = notice.title.trim().takeUnless { it.isEmpty() || genericTitle.containsMatchIn(it.folded()) }
        if (notice.source.isWallet && title != null) return title
        val after = text.substring(amount.last + 1)
        val places = place.findAll(text).toList()
        val own = places.any { ownAccount.containsMatchIn(it.groupValues[1]) }
        val found = places.firstOrNull { !ownAccount.containsMatchIn(it.groupValues[1]) } ?: debit.find(text) ?: party.find(after)
        val named = found?.groupValues?.get(1)?.replace(intoOwnAccount, "")?.trim()?.trimEnd('.')?.takeUnless { ownAccount.containsMatchIn(it) }
            ?: if (own) transferReason.find(text)?.groupValues?.get(1)?.trim() ?: "Transferencia" else title.orEmpty()
        // "Traspaso a tu Save de 50 €" names no shop, but the word is what tells two legs of a move apart from a purchase.
        return if (named.isEmpty() && "traspaso" in folded) "Traspaso" else named
    }
}
