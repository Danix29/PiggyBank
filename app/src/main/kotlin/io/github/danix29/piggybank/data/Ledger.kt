package io.github.danix29.piggybank.data

import androidx.room.withTransaction
import io.github.danix29.piggybank.WorkHints
import io.github.danix29.piggybank.core.Alias
import io.github.danix29.piggybank.core.Categorizer
import io.github.danix29.piggybank.core.Category
import io.github.danix29.piggybank.core.Deduplicator
import io.github.danix29.piggybank.core.Entry
import io.github.danix29.piggybank.core.Kind
import io.github.danix29.piggybank.core.Match
import io.github.danix29.piggybank.core.Money
import io.github.danix29.piggybank.core.Notice
import io.github.danix29.piggybank.core.NoticeParser
import io.github.danix29.piggybank.core.ParseResult
import io.github.danix29.piggybank.core.Parsed
import io.github.danix29.piggybank.core.Reason
import io.github.danix29.piggybank.core.Repost
import io.github.danix29.piggybank.core.Source
import io.github.danix29.piggybank.core.Statement
import io.github.danix29.piggybank.core.StatementRow
import io.github.danix29.piggybank.core.following
import io.github.danix29.piggybank.core.matchesCharge
import io.github.danix29.piggybank.core.ruleKey
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

data class RawNotice(val source: Source, val key: String, val title: String, val text: String, val originAt: Long)

data class StatementResult(val added: Int, val known: Int)

/** Single writer of the ledger. Every public operation is one transaction. */
class Ledger(
    private val db: PiggyDatabase,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val now: () -> Long = System::currentTimeMillis,
    private val hints: WorkHints? = null,
    private val onChange: suspend () -> Unit = {},
) {
    private val dao = db.dao()
    private val lastStamp = AtomicLong()

    /** Strictly increasing, so two changes in the same millisecond are never confused. */
    private fun stamp(): Long = lastStamp.updateAndGet { maxOf(it + 1, now()) }

    suspend fun changed() = onChange()

    /** Stores the notice first, then processes it. Rereading a known notice is a no-op. */
    suspend fun ingest(raw: RawNotice) {
        val stored = db.withTransaction {
            // An app may update a notice in place ("processing" -> amount); only a finished one blocks the update.
            val isNew = dao.noticesByKey(raw.key).none {
                it.source == raw.source && it.originAt == raw.originAt &&
                    (it.status == NoticeStatus.DONE || (it.title == raw.title && it.text == raw.text))
            }
            if (isNew) {
                hints?.hasPendingNotices = true
                dao.addNotice(
                    NoticeEntity(source = raw.source, notifKey = raw.key, title = raw.title, text = raw.text, originAt = raw.originAt),
                )
            }
            isNew
        }
        if (stored) processPending()
    }

    suspend fun processPending() {
        val ids = dao.pendingNotices()
        ids.forEach { id -> db.withTransaction { process(id) } }
        hints?.hasPendingNotices = dao.hasPendingNotices()
        if (ids.isNotEmpty()) onChange()
    }

    private suspend fun process(id: Long) {
        val notice = dao.notice(id)?.takeIf { it.status == NoticeStatus.PENDING } ?: return
        val result = runCatching { NoticeParser.parse(Notice(notice.source, notice.title, notice.text, notice.originAt)) }
            .getOrDefault(ParseResult.Unrecognized)
        val updated = when (result) {
            is ParseResult.Ignored -> notice.copy(status = NoticeStatus.IGNORED)
            ParseResult.Unrecognized -> notice.copy(status = NoticeStatus.UNRECOGNIZED)
            is ParseResult.Movement ->
                notice.copy(status = NoticeStatus.DONE, movementId = record(result.parsed, notice))
        }
        dao.updateNotice(updated)
    }

    private suspend fun record(parsed: Parsed, notice: NoticeEntity): Long {
        val repeated = dao.noticesByKey(notice.notifKey).firstOrNull {
            it.id != notice.id && it.movementId != null && it.title == notice.title && it.text == notice.text &&
                Deduplicator.repost(notice.originAt - it.originAt) == Repost.ASK
        }
        val match = repeated?.let { Match.Review(it.movementId!!, Reason.REPEATED) }
            ?: Deduplicator.match(parsed, recentEntries(parsed.at), aliases())
        val id = when (match) {
            Match.New -> create(parsed)
            is Match.Merge -> match.id
            is Match.Review -> create(parsed) { it.copy(reviewOf = match.id, reviewReason = match.reason) }
            is Match.Transfer -> create(parsed) { it.copy(transferId = match.id, category = Category.SAVINGS) }.also { link(match.id, it) }
        }
        dao.addPart(parsed.toPart(id, notice.id))
        if (match is Match.Merge) derive(id)
        settle(id)
        return id
    }

    private suspend fun link(id: Long, other: Long) {
        val movement = dao.movement(id) ?: return
        dao.updateMovement(movement.copy(transferId = other, category = Category.SAVINGS))
        settle(id)
    }

    private suspend fun recentEntries(at: Long): List<Entry> {
        val movements = dao.matchable(at - Deduplicator.REVIEW_WINDOW, at + Deduplicator.REVIEW_WINDOW)
        val sources = movements.map { it.id }.chunked(500).flatMap { dao.partsOf(it) }.groupBy({ it.movementId }, { it.source })
        return movements.map {
            Entry(
                it.id, Money(it.amountMinor, it.currency), it.concept, it.kind, it.at, it.accountId, it.cardLast4,
                sources[it.id].orEmpty().toSet(), linked = it.transferId != null,
            )
        }
    }

    private suspend fun aliases() = dao.aliases().map { Alias.of(it.first, it.second) }.toSet()

    private suspend fun categorizer() = Categorizer(dao.rules().associate { it.merchantKey to it.category })

    private suspend fun create(parsed: Parsed, adjust: (MovementEntity) -> MovementEntity = { it }): Long = dao.addMovement(
        adjust(
            MovementEntity(
                uid = UUID.randomUUID().toString(), amountMinor = parsed.amount.minor, currency = parsed.amount.currency,
                concept = parsed.concept, kind = parsed.kind, at = parsed.at, accountId = parsed.accountId,
                cardLast4 = parsed.cardLast4, category = categorizer().categorize(parsed.concept, parsed.kind),
                needsCheck = !parsed.confident,
            ),
        ),
    )

    private fun Parsed.toPart(movementId: Long, noticeId: Long) = PartEntity(
        movementId = movementId, noticeId = noticeId, source = source, amountMinor = amount.minor, currency = amount.currency,
        concept = concept, kind = kind, at = at, accountId = accountId, cardLast4 = cardLast4, confident = confident,
    )

    /** Rebuilds a movement from its parts. The bank wins over the wallet, and the user over both. */
    private suspend fun derive(id: Long) {
        val movement = dao.movement(id) ?: return
        val parts = dao.parts(id).sortedBy { it.source.isWallet }
        val main = parts.firstOrNull() ?: return
        val accountId = parts.firstNotNullOfOrNull { it.accountId } ?: movement.accountId
        val last4 = parts.firstNotNullOfOrNull { it.cardLast4 }
        if (movement.fixed) {
            dao.updateMovement(movement.copy(accountId = movement.accountId ?: accountId, cardLast4 = last4))
            return
        }
        val concept = parts.firstOrNull { it.concept.isNotEmpty() }?.concept.orEmpty()
        val keepCategory = movement.categoryByUser || movement.transferId != null
        dao.updateMovement(
            movement.copy(
                amountMinor = main.amountMinor, currency = main.currency, concept = concept, kind = main.kind,
                at = parts.minOf { it.at }, accountId = accountId, cardLast4 = last4,
                category = if (keepCategory) movement.category else categorizer().categorize(concept, main.kind),
                needsCheck = parts.none { it.confident },
            ),
        )
    }

    /** Last step of every change: match its recurring payment and queue it for synchronization. */
    private suspend fun settle(id: Long) {
        var movement = dao.movement(id) ?: return
        if (!movement.pending && !movement.imported && movement.recurringId == null && movement.transferId == null) {
            val payment = dao.recurring().firstOrNull {
                matchesCharge(it.toCore(), movement.concept, movement.amountMinor, movement.accountId, movement.date(zone))
            }
            if (payment != null) {
                dao.putRecurring(payment.copy(nextDueDay = payment.toCore().following().toEpochDay()))
                movement = movement.copy(recurringId = payment.id)
                dao.updateMovement(movement)
            }
        }
        enqueue(listOf(movement))
    }

    /** What is still pending does not count anywhere, so the sheet must not have it. */
    private suspend fun enqueue(movements: List<MovementEntity>, deleted: Boolean = false) {
        if (movements.isEmpty()) return
        hints?.hasPendingOutbox = true
        dao.putOutbox(movements.map { OutboxEntity(it.uid, deleted = deleted || it.pending, changedAt = stamp()) })
    }

    private suspend fun change(block: suspend () -> Unit) {
        db.withTransaction { block() }
        onChange()
    }

    private suspend fun edit(id: Long, transform: (MovementEntity) -> MovementEntity) = change {
        dao.movement(id)?.let { dao.updateMovement(transform(it)); settle(id) }
    }

    suspend fun resolveReview(id: Long, same: Boolean) = change {
        val doubt = dao.movement(id) ?: return@change
        val target = doubt.reviewOf?.let { dao.movement(it) }
        if (!same || target == null) {
            dao.updateMovement(doubt.copy(reviewOf = null, reviewReason = null))
            settle(id)
            return@change
        }
        if (doubt.reviewReason == Reason.DIFFERENT_MERCHANT) {
            val alias = Alias.of(doubt.concept, target.concept)
            dao.putAlias(AliasEntity(alias.first, alias.second))
        }
        if (doubt.reviewReason != Reason.REPEATED) {
            dao.parts(id).forEach { dao.updatePart(it.copy(movementId = target.id)) }
        }
        dao.moveNotices(id, target.id)
        dao.reviewsOf(id).forEach { dao.updateMovement(it.copy(reviewOf = target.id)) }
        remove(doubt)
        derive(target.id)
        settle(target.id)
    }

    /** Splits a merged movement. Notices already stored never match again, so the decision sticks. */
    suspend fun unmerge(id: Long) = change {
        val parts = dao.parts(id).sortedBy { it.source.isWallet }
        parts.drop(1).forEach { part ->
            val newId = create(part.parsed())
            dao.updatePart(part.copy(movementId = newId))
            dao.notice(part.noticeId)?.let { dao.updateNotice(it.copy(movementId = newId)) }
            settle(newId)
        }
        derive(id)
        settle(id)
    }

    suspend fun unlinkTransfer(id: Long) = change {
        val first = dao.movement(id) ?: return@change
        listOfNotNull(first, first.transferId?.let { dao.movement(it) }).forEach {
            val category = categorizer().categorize(it.concept, it.kind)
            dao.updateMovement(it.copy(transferId = null, category = category))
            settle(it.id)
        }
    }

    suspend fun confirmDirection(id: Long, income: Boolean) = edit(id) {
        it.copy(amountMinor = if (income) abs(it.amountMinor) else -abs(it.amountMinor), needsCheck = false, fixed = true)
    }

    /** The correction is remembered for the next purchases in the same shop. */
    suspend fun setCategory(id: Long, category: Category) = change {
        val movement = dao.movement(id) ?: return@change
        dao.updateMovement(movement.copy(category = category, categoryByUser = true))
        settle(id)
        val key = ruleKey(movement.concept, movement.kind)
        if (key.isNotEmpty()) dao.putRule(RuleEntity(key, category))
    }

    suspend fun addManual(amountMinor: Long, concept: String, category: Category, accountId: String?, at: Long) = change {
        val id = dao.addMovement(
            MovementEntity(
                uid = UUID.randomUUID().toString(), amountMinor = amountMinor, concept = concept.trim(), kind = Kind.OTHER,
                at = at, accountId = accountId, category = category, categoryByUser = true, fixed = true,
            ),
        )
        settle(id)
    }

    suspend fun update(id: Long, amountMinor: Long, concept: String, accountId: String?, at: Long) = edit(id) {
        it.copy(amountMinor = amountMinor, currency = EUR, concept = concept.trim(), accountId = accountId, at = at, needsCheck = false, fixed = true)
    }

    /** The notice stays stored without a movement, so rereading it does not bring the movement back. */
    suspend fun delete(id: Long) = change {
        val movement = dao.movement(id) ?: return@change
        dao.moveNotices(id, null)
        dao.reviewsOf(id).forEach { dao.updateMovement(it.copy(reviewOf = null, reviewReason = null)); settle(it.id) }
        movement.transferId?.let { dao.movement(it) }?.let { dao.updateMovement(it.copy(transferId = null)); settle(it.id) }
        dao.deleteParts(id)
        remove(movement)
    }

    private suspend fun remove(movement: MovementEntity) {
        dao.deleteMovement(movement)
        enqueue(listOf(movement), deleted = true)
    }

    /** Gives a captured movement the identity it already has in the imported data. */
    suspend fun adopt(id: Long, uid: String) {
        val movement = dao.movement(id) ?: return
        dao.forgetOutbox(movement.uid)
        dao.updateMovement(movement.copy(uid = uid))
        settle(id)
    }

    /**
     * Adds the rows that are not in the account yet. Each known movement answers for one row only, so importing the same
     * statement twice adds nothing and two equal purchases stay as two.
     * With [updateBalance] the account takes the last balance, plus what was captured after the statement.
     */
    suspend fun importStatement(accountId: String, statement: Statement, updateBalance: Boolean): StatementResult = db.withTransaction {
        val present = dao.movementsOfAccount(accountId).filter { it.currency == EUR && it.reviewOf == null }
            .groupByTo(HashMap(), { it.amountMinor }) { it to it.date(zone) }
        fun take(row: StatementRow, days: Long): MovementEntity? {
            val equal = present[row.amountMinor] ?: return null
            // The bank may date a captured payment days later, but a date read from a statement does not change.
            val match = equal.filter { (movement, day) -> abs(ChronoUnit.DAYS.between(day, row.date)) <= if (movement.imported) 0 else days }
                .minByOrNull { (_, day) -> abs(ChronoUnit.DAYS.between(day, row.date)) } ?: return null
            equal.remove(match)
            return match.first
        }
        // Exact dates first, so a payment of the day before does not take the place of another.
        val unmatched = statement.rows.filter { take(it, 0) == null }.filter { take(it, 3) == null }
        val categorizer = categorizer()
        val new = unmatched.map { row ->
            MovementEntity(
                uid = UUID.randomUUID().toString(), amountMinor = row.amountMinor, concept = row.concept, kind = row.kind,
                at = row.date.atTime(12, 0).atZone(zone).toInstant().toEpochMilli(), accountId = accountId,
                category = categorizer.categorize(row.concept, row.kind), fixed = true, imported = true,
            )
        }
        dao.addMovements(new)
        enqueue(new)
        val last = statement.lastBalance
        if (updateBalance && last != null) {
            val later = present.values.flatten().filter { (movement, day) -> !movement.imported && !movement.pending && day >= statement.rows.last().date }
            dao.accounts().find { it.id == accountId }
                ?.let { dao.putAccount(it.copy(openingMinor = last + later.sumOf { (movement, _) -> movement.amountMinor }, openingAt = now())) }
        }
        StatementResult(added = unmatched.size, known = statement.rows.size - unmatched.size)
    }.also { onChange() }

    suspend fun setBalance(accountId: String, minor: Long?) = change {
        dao.accounts().find { it.id == accountId }
            ?.let { dao.putAccount(it.copy(openingMinor = minor, openingAt = now())) }
    }

    /** [prefix] is the app it belongs to; without one the account stands on its own. */
    suspend fun addAccount(prefix: String, label: String, minor: Long?) = change {
        val id = prefix.ifEmpty { "own" } + "_" + UUID.randomUUID().toString().take(8)
        dao.putAccount(AccountEntity(id, label.trim(), minor, now()))
    }

    /** Without [minor] only the name changes, so the balance keeps counting from where it did. */
    suspend fun editAccount(id: String, label: String, minor: Long?) = change {
        val account = dao.accounts().find { it.id == id } ?: return@change
        val renamed = account.copy(label = label.trim())
        dao.putAccount(if (minor == null) renamed else renamed.copy(openingMinor = minor, openingAt = now()))
        if (renamed.label != account.label) enqueue(dao.movementsOfAccount(id).filter { !it.fromPc })
    }

    /** Its movements stay, without account. The ones that receive notices cannot be removed. */
    suspend fun removeAccount(id: String) = change {
        if (Source.entries.any { it.accountId == id }) return@change
        dao.movementsOfAccount(id).forEach {
            dao.updateMovement(it.copy(accountId = null))
            settle(it.id)
        }
        dao.deleteRecurringOfAccount(id)
        dao.deleteAccount(id)
    }

    suspend fun setBudget(category: Category, limitMinor: Long?) = change {
        if (limitMinor == null || limitMinor <= 0) dao.deleteBudget(category) else dao.putBudget(BudgetEntity(category, limitMinor))
    }

    suspend fun saveRecurring(recurring: RecurringEntity) = change { dao.putRecurring(recurring) }

    suspend fun deleteRecurring(id: Long) = change { dao.deleteRecurring(id) }

    /** Used both for "already paid" and for "skip this one". */
    suspend fun advanceRecurring(id: Long) = change {
        dao.recurring(id)?.let { dao.putRecurring(it.copy(nextDueDay = it.toCore().following().toEpochDay())) }
    }

    suspend fun dismissSuggestion(suggestion: DismissedSuggestionEntity) = dao.dismissSuggestion(suggestion)

    suspend fun dismissNotice(id: Long) = dao.dismissNotice(id)

    suspend fun purge(days: Long = 90) {
        val before = now() - days * 86_400_000L
        dao.purgeNotices(before)
        dao.purgeAlerts(before)
    }
}

/** Current balance of every account whose starting point is known. */
fun balances(accounts: List<AccountEntity>, movements: List<MovementEntity>): Map<String, Long> =
    accounts.filter { it.openingMinor != null }.associate { account ->
        account.id to account.openingMinor!! + movements.sumOf {
            if (it.accountId == account.id && it.at > account.openingAt && !it.pending && !it.imported) it.amountMinor else 0L
        }
    }
